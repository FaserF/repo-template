"""Pure-stdlib Linux and container hardware telemetry probe with TTL caching."""

from __future__ import annotations

import logging
import os
import shutil
import time
from pathlib import Path
from typing import Any

_LOGGER = logging.getLogger(__name__)

_PROC_LOADAVG = Path("/proc/loadavg")
_PROC_MEMINFO = Path("/proc/meminfo")
_CGROUP_MEM_MAX = Path("/sys/fs/cgroup/memory.max")
_CGROUP_MEM_CURRENT = Path("/sys/fs/cgroup/memory.current")
_POWER_SUPPLY_DIR = Path("/sys/class/power_supply")
_THERMAL_DIR = Path("/sys/class/thermal")

_CACHE: dict[str, tuple[float, dict[str, Any]]] = {}


def clear_hardware_metrics_cache() -> None:
    """Clear the in-memory hardware telemetry TTL cache."""
    _CACHE.clear()


def _read_load_1m(path: Path | None = None) -> float:
    target = _PROC_LOADAVG if path is None else path
    try:
        content = target.read_text(encoding="utf-8").strip()
        if not content:
            return 0.0
        return max(0.0, float(content.split()[0]))
    except (OSError, ValueError, IndexError) as exc:
        _LOGGER.debug("Unable to read loadavg from %s: %s", target, exc)
        return 0.0


def _read_meminfo_bytes(path: Path | None = None) -> tuple[int, int]:
    """Return (MemTotal, MemAvailable) in bytes from /proc/meminfo."""
    target = _PROC_MEMINFO if path is None else path
    total_kb = 0
    avail_kb = 0
    has_avail = False
    free_kb = 0
    try:
        for line in target.read_text(encoding="utf-8").splitlines():
            parts = line.split()
            if len(parts) < 2:
                continue
            key = parts[0].rstrip(":")
            if key == "MemTotal":
                total_kb = int(parts[1])
            elif key == "MemAvailable":
                avail_kb = int(parts[1])
                has_avail = True
            elif key == "MemFree":
                free_kb = int(parts[1])
    except (OSError, ValueError) as exc:
        _LOGGER.debug("Unable to read meminfo from %s: %s", target, exc)
        return 0, 0
    effective_avail_kb = avail_kb if has_avail else free_kb
    return max(0, total_kb * 1024), max(0, effective_avail_kb * 1024)


def _read_cgroup_memory_bytes(
    max_path: Path | None = None,
    current_path: Path | None = None,
) -> tuple[int | None, int | None]:
    """Return finite cgroup v2 (memory.max, memory.current) in bytes when available."""
    max_target = _CGROUP_MEM_MAX if max_path is None else max_path
    cur_target = _CGROUP_MEM_CURRENT if current_path is None else current_path
    try:
        raw_max = max_target.read_text(encoding="utf-8").strip()
        if not raw_max or raw_max == "max":
            return None, None
        limit_bytes = int(raw_max)
        if limit_bytes <= 0:
            return None, None
    except (OSError, ValueError) as exc:
        _LOGGER.debug("Unable to read cgroup memory.max from %s: %s", max_target, exc)
        return None, None

    try:
        raw_cur = cur_target.read_text(encoding="utf-8").strip()
        current_bytes = max(0, int(raw_cur))
    except (OSError, ValueError) as exc:
        _LOGGER.debug(
            "Unable to read cgroup memory.current from %s: %s", cur_target, exc
        )
        return limit_bytes, None
    return limit_bytes, current_bytes


def _read_disk_gb(work_dir: str) -> tuple[float, float]:
    try:
        usage = shutil.disk_usage(work_dir)
        gib = 1024**3
        return round(usage.free / gib, 2), round(usage.total / gib, 2)
    except OSError as exc:
        _LOGGER.debug("Unable to read disk usage for %s: %s", work_dir, exc)
        return 0.0, 0.0


def _read_battery_status(base_dir: Path | None = None) -> tuple[int | None, bool]:
    target_dir = _POWER_SUPPLY_DIR if base_dir is None else base_dir
    if not target_dir.is_dir():
        return None, False
    capacities: list[int] = []
    on_battery = False
    try:
        entries = sorted(target_dir.glob("BAT*"))
    except OSError as exc:
        _LOGGER.debug("Unable to list power supplies in %s: %s", target_dir, exc)
        return None, False

    for entry in entries:
        cap_path = entry / "capacity"
        status_path = entry / "status"
        try:
            if cap_path.is_file():
                val = int(cap_path.read_text(encoding="utf-8").strip())
                capacities.append(max(0, min(100, val)))
        except (OSError, ValueError) as exc:
            _LOGGER.debug("Unable to read battery capacity %s: %s", cap_path, exc)
        try:
            if status_path.is_file():
                status = status_path.read_text(encoding="utf-8").strip().lower()
                if status == "discharging":
                    on_battery = True
        except OSError as exc:
            _LOGGER.debug("Unable to read battery status %s: %s", status_path, exc)

    if not capacities:
        return None, on_battery
    return round(sum(capacities) / len(capacities)), on_battery


def _read_thermal_c(base_dir: Path | None = None) -> float | None:
    target_dir = _THERMAL_DIR if base_dir is None else base_dir
    if not target_dir.is_dir():
        return None
    temps: list[float] = []
    try:
        entries = sorted(target_dir.glob("thermal_zone*/temp"))
    except OSError as exc:
        _LOGGER.debug("Unable to list thermal zones in %s: %s", target_dir, exc)
        return None

    for temp_path in entries:
        try:
            raw = int(temp_path.read_text(encoding="utf-8").strip())
            if raw > 0:
                temps.append(round(raw / 1000.0, 1))
        except (OSError, ValueError) as exc:
            _LOGGER.debug("Unable to read thermal zone %s: %s", temp_path, exc)
    return max(temps) if temps else None


def collect_hardware_metrics(
    work_dir: str = "/",
    *,
    ttl_seconds: float = 10.0,
    force: bool = False,
) -> dict[str, Any]:
    """Collect host/container CPU, RAM, disk, battery, and thermal telemetry."""
    now = time.monotonic()
    if not force and ttl_seconds > 0:
        cached = _CACHE.get(work_dir)
        if cached is not None and (now - cached[0]) < ttl_seconds:
            return dict(cached[1])

    cpu_count = max(1, os.cpu_count() or 1)
    load_1m = round(_read_load_1m(), 2)
    cpu_load_pct = round(min(100.0, max(0.0, (load_1m / cpu_count) * 100.0)), 1)

    host_total, host_avail = _read_meminfo_bytes()
    cg_limit, cg_current = _read_cgroup_memory_bytes()

    if cg_limit is not None and (host_total <= 0 or cg_limit < host_total):
        total_bytes = cg_limit
        if cg_current is not None:
            cg_avail = max(0, cg_limit - cg_current)
            avail_bytes = min(host_avail, cg_avail) if host_avail > 0 else cg_avail
        else:
            avail_bytes = min(host_avail, cg_limit) if host_avail > 0 else cg_limit
    else:
        total_bytes = host_total
        avail_bytes = host_avail

    mib = 1024 * 1024
    ram_total_mb = total_bytes // mib
    ram_free_mb = min(ram_total_mb, avail_bytes // mib) if ram_total_mb > 0 else 0
    ram_used_pct = (
        round(((ram_total_mb - ram_free_mb) / ram_total_mb) * 100.0, 1)
        if ram_total_mb > 0
        else 0.0
    )

    disk_free_gb, disk_total_gb = _read_disk_gb(work_dir)
    battery_pct, on_battery = _read_battery_status()
    thermal_c = _read_thermal_c()

    metrics: dict[str, Any] = {
        "cpu_count": cpu_count,
        "load_1m": load_1m,
        "cpu_load_pct": cpu_load_pct,
        "ram_total_mb": ram_total_mb,
        "ram_free_mb": ram_free_mb,
        "ram_used_pct": ram_used_pct,
        "disk_free_gb": disk_free_gb,
        "disk_total_gb": disk_total_gb,
        "battery_pct": battery_pct,
        "on_battery": on_battery,
        "thermal_c": thermal_c,
    }
    _CACHE[work_dir] = (now, metrics)
    return dict(metrics)


__all__ = ["clear_hardware_metrics_cache", "collect_hardware_metrics"]

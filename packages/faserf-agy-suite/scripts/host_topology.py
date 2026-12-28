"""Self-host, container-on-host, and bind-mount topology detector for faserf-agy-suite."""

from __future__ import annotations

import ipaddress
import json
import logging
import os
import re
import socket
import tempfile
import time
from collections.abc import Iterable
from pathlib import Path
from typing import Any

logger = logging.getLogger("faserf_agy_suite.host_topology")


def _default_cache_path() -> Path:
    runtime_dir = os.environ.get("XDG_RUNTIME_DIR", "").strip()
    base = Path(runtime_dir) if runtime_dir else Path(tempfile.gettempdir())
    uid = os.getuid() if hasattr(os, "getuid") else 0
    return base / f"agy_host_topology_{uid}.json"


CACHE_PATH = _default_cache_path()
CACHE_SCHEMA_VERSION = 2
CACHE_TTL_S = 600
_KEY_DESTINATIONS = (
    "/root/GitHub",
    "/root/workspaces",
    "/root/.gemini",
    "/opt/antigravity-config",
    "/host",
    "/hostfs",
    "/mnt/host",
    "/rootfs",
)
_HOST_OS_DESTINATIONS = ("/host", "/hostfs", "/mnt/host", "/rootfs")
_RUNNER_TOOLCACHE_CANDIDATES = (
    "/opt/hostedtoolcache",
    "/opt/docker/data/github-runners/toolcache",
)


def _strip_user(target: str) -> str:
    raw = str(target or "").strip().lower()
    if "@" in raw:
        raw = raw.rsplit("@", 1)[-1]
    if ":" in raw and raw.count(":") == 1:
        raw = raw.split(":", 1)[0]
    return raw.strip("[] ")


def _is_ip_literal(value: str) -> bool:
    try:
        ipaddress.ip_address(value)
        return True
    except ValueError:
        return False


def _sanitize_aliases(raw_aliases: Iterable[Any]) -> set[str]:
    clean: set[str] = set()
    for item in raw_aliases:
        tok = str(item or "").strip().lower()
        if not tok or tok.isdigit():
            continue
        clean.add(tok)
    return clean


def _parse_mountinfo() -> list[dict[str, Any]]:
    mountinfo = Path("/proc/self/mountinfo")
    if not mountinfo.is_file():
        return []
    out: list[dict[str, Any]] = []
    try:
        for line in mountinfo.read_text(encoding="utf-8", errors="replace").splitlines():
            parts = line.split()
            if len(parts) < 5 or "-" not in parts:
                continue
            sep = parts.index("-")
            root_path = parts[3]
            dest = parts[4]
            opts = parts[5].split(",") if len(parts) > 5 else []
            fstype = parts[sep + 1] if len(parts) > sep + 1 else ""
            if dest in _KEY_DESTINATIONS or dest.startswith("/host"):
                out.append(
                    {
                        "source": root_path,
                        "dest": dest,
                        "rw": "rw" in opts,
                        "fstype": fstype,
                    }
                )
    except OSError:
        return []
    return out


def _detect_host_runner_cache(mounts: list[dict[str, Any]]) -> dict[str, str]:
    info: dict[str, str] = {}
    for cand in _RUNNER_TOOLCACHE_CANDIDATES:
        if Path(cand).is_dir():
            info["local_toolcache"] = cand
            break
    # Infer host-side runner cache path when workspaces share the standard docker layout
    for m in mounts:
        src = str(m.get("source") or "")
        match = re.match(r"^(/opt/docker/data)/", src)
        if match:
            info["inferred_host_toolcache"] = f"{match.group(1)}/github-runners/toolcache"
            info["inferred_host_gradle_cache"] = f"{match.group(1)}/github-runners/gradle-cache"
            break
    return info


def detect_local_topology(*, force_refresh: bool = False) -> dict[str, Any]:
    """Detect whether this runtime executes inside Docker on a host node and list mounts."""
    if not force_refresh and CACHE_PATH.is_file():
        try:
            cached = json.loads(CACHE_PATH.read_text(encoding="utf-8"))
            if (
                isinstance(cached, dict)
                and cached.get("schema_version") == CACHE_SCHEMA_VERSION
                and time.time() - float(cached.get("checked_at", 0)) < CACHE_TTL_S
                and cached.get("agy_node") == os.getenv("AGY_NODE", "").strip().lower()
                and cached.get("hostname") == (os.getenv("HOSTNAME") or socket.gethostname()).strip().lower()
            ):
                cached["self_aliases"] = sorted(_sanitize_aliases(cached.get("self_aliases") or ()))
                return cached
        except (OSError, ValueError, TypeError) as exc:
            logger.debug("Topology cache read skipped: %s", exc)

    in_docker = os.getenv("IN_DOCKER", "").strip().lower() in ("1", "true", "yes") or Path("/.dockerenv").exists()
    hostname = (os.getenv("HOSTNAME") or socket.gethostname()).strip().lower()
    agy_node = os.getenv("AGY_NODE", "").strip().lower()
    remote_name = os.getenv("AGY_REMOTE_NAME", "").strip()
    docker_sock = Path("/var/run/docker.sock").exists()
    host_ssh_target = _strip_user(os.getenv("HOST_SSH_TARGET", ""))
    mounts = _parse_mountinfo()
    host_os_mounts = [m["dest"] for m in mounts if m["dest"] in _HOST_OS_DESTINATIONS]
    runner_cache = _detect_host_runner_cache(mounts)

    aliases: set[str] = {"localhost", "127.0.0.1", "::1"}
    for cand in (hostname, agy_node, host_ssh_target):
        if cand:
            aliases.add(cand)
            if "." in cand and not _is_ip_literal(cand):
                short = cand.split(".", 1)[0]
                if short and not short.isdigit():
                    aliases.add(short)
    if agy_node:
        aliases.add(f"{agy_node}-worker")
    if hostname.endswith("-worker"):
        aliases.add(hostname[: -len("-worker")])

    topo: dict[str, Any] = {
        "schema_version": CACHE_SCHEMA_VERSION,
        "in_docker": in_docker,
        "hostname": hostname,
        "agy_node": agy_node,
        "remote_name": remote_name,
        "host_ssh_target": host_ssh_target,
        "docker_sock": docker_sock,
        "host_mounts": mounts,
        "host_os_mounts": host_os_mounts,
        "runner_cache": runner_cache,
        "self_aliases": sorted(aliases),
        "checked_at": int(time.time()),
    }
    try:
        CACHE_PATH.write_text(json.dumps(topo, ensure_ascii=False), encoding="utf-8")
    except OSError as exc:
        logger.debug("Topology cache write skipped: %s", exc)
    return topo


def _matches_self_alias(candidate: str, aliases: set[str], agy_node: str) -> bool:
    norm = _strip_user(candidate)
    if not norm:
        return False
    if norm in aliases:
        return True
    if not _is_ip_literal(norm):
        short = norm.split(".", 1)[0]
        if short and not short.isdigit() and short in aliases:
            return True
        if agy_node and (short == agy_node or short == f"{agy_node}-worker"):
            return True
    return False


def is_self_target(
    target: str,
    cfg: dict[str, Any] | None = None,
    *,
    topo: dict[str, Any] | None = None,
    extra_targets: Iterable[str] = (),
) -> bool:
    """Return True if an SSH host alias, hostname, or IP refers to the current host."""
    data = topo if topo is not None else detect_local_topology()
    aliases = _sanitize_aliases(data.get("self_aliases") or ())
    agy_node = str(data.get("agy_node") or "").strip().lower()
    for cand in (target, *extra_targets):
        if _matches_self_alias(cand, aliases, agy_node):
            return True
    if not cfg:
        return False
    target_norm = _strip_user(target)
    for entry in cfg.get("ssh", {}).get("hosts") or ():
        if not isinstance(entry, dict):
            continue
        alias = str(entry.get("alias") or "").strip().lower()
        ssh_host = str(entry.get("ssh_host") or "").strip().lower()
        fallbacks = [str(f).strip().lower() for f in (entry.get("fallback_hosts") or ()) if str(f).strip()]
        if target_norm in (alias, _strip_user(ssh_host), *(_strip_user(f) for f in fallbacks)):
            for cand in (alias, ssh_host, *fallbacks):
                if _matches_self_alias(cand, aliases, agy_node):
                    return True
    return False


def format_topology_banner(topo: dict[str, Any] | None = None) -> str:
    """Format a compact 2-line topology notice for SessionStart & Turn-0 hooks."""
    data = topo if topo is not None else detect_local_topology()
    node = data.get("agy_node") or data.get("hostname") or "local"
    label = data.get("remote_name") or data.get("hostname") or node
    runtime = "Docker container" if data.get("in_docker") else "native host"
    mount_bits = [f"{m['dest']}({('rw' if m['rw'] else 'ro')})" for m in (data.get("host_mounts") or ())[:5]]
    if data.get("docker_sock"):
        mount_bits.append("docker.sock(rw)")
    if data.get("host_os_mounts"):
        mount_bits.append(f"host_os={','.join(data['host_os_mounts'])}")
    rc = data.get("runner_cache") or {}
    cache_hint = (
        f" Host runner toolcache: {rc['inferred_host_toolcache']}."
        if rc.get("inferred_host_toolcache") and data.get("docker_sock")
        else ""
    )
    mounts_str = ", ".join(mount_bits) if mount_bits else "none"
    return (
        f"[SELF-HOST TOPOLOGY] Running as {runtime} on host '{node}' ({label}). Mounts: {mounts_str}.{cache_hint}\n"
        f"NEVER SSH or route via Tailnet to self-node '{node}' (you are already on this host — run locally or via local Docker daemon)."
    )

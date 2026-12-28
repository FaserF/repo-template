"""Opt-in 24h cached plugin update checker (zero network when disabled)."""

from __future__ import annotations

import json
import logging
import os
import re
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

from config_store import load_config, plugin_root, save_config, suite_data_dir

_SEMVER_RE = re.compile(r"v?(\d+)\.(\d+)\.(\d+)(?:[-+].*)?$")


def _cache_path() -> Path:
    return suite_data_dir() / "update-check-cache.json"


def _parse_semver(raw: str) -> tuple[int, int, int] | None:
    m = _SEMVER_RE.search(str(raw or "").strip())
    if not m:
        return None
    return (int(m.group(1)), int(m.group(2)), int(m.group(3)))


def is_newer_version(latest: str, current: str) -> bool:
    """Return True when semantic version `latest` is strictly greater than `current`."""
    lat = _parse_semver(latest)
    cur = _parse_semver(current)
    return bool(lat and cur and lat > cur)


def current_plugin_version() -> str:
    """Read current version from plugin.json."""
    try:
        data = json.loads((plugin_root() / "plugin.json").read_text(encoding="utf-8"))
        return str(data.get("version") or "0.0.0").strip()
    except (OSError, ValueError):
        return "0.0.0"


def _load_cache() -> dict[str, Any]:
    path = _cache_path()
    if not path.is_file():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _save_cache(data: dict[str, Any]) -> None:
    path = _cache_path()
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    except OSError:
        return


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):  # type: ignore[override]
        return None


def _probe_latest_tag(repo: str, timeout_s: float = 3.0) -> str:
    """Bounded rate-limit-free check against upstream plugin.json (fallback: GitHub releases/latest)."""
    safe_repo = repo.strip().strip("/")
    if "/" not in safe_repo:
        return ""
    raw_url = f"https://raw.githubusercontent.com/{safe_repo}/main/packages/faserf-agy-suite/plugin.json"
    req_raw = urllib.request.Request(raw_url, headers={"User-Agent": "faserf-agy-suite-update-check"})
    try:
        with urllib.request.urlopen(req_raw, timeout=timeout_s) as resp:
            parsed = json.loads(resp.read(16384).decode("utf-8", errors="replace"))
            ver = str(parsed.get("version") or "").strip().lstrip("v")
            if ver:
                return ver
    except (urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
        logging.getLogger(__name__).debug("raw plugin.json update probe skipped: %s", exc)
    url = f"https://github.com/{safe_repo}/releases/latest"
    opener = urllib.request.build_opener(_NoRedirect)
    req = urllib.request.Request(url, method="HEAD", headers={"User-Agent": "faserf-agy-suite-update-check"})
    try:
        with opener.open(req, timeout=timeout_s) as resp:
            loc = str(resp.headers.get("Location") or "")
    except urllib.error.HTTPError as exc:
        loc = str(exc.headers.get("Location") or "") if exc.headers else ""
    except (urllib.error.URLError, TimeoutError, OSError):
        return ""
    if "/releases/tag/" not in loc:
        return ""
    return loc.rsplit("/releases/tag/", 1)[-1].strip().lstrip("v")


def check_for_updates(
    *,
    force: bool = False,
    cfg: dict[str, Any] | None = None,
    probe_fn: Any = None,
    now_ts: float | None = None,
) -> dict[str, Any]:
    """Check for newer plugin release when opt-in update alerts are enabled."""
    active_cfg = cfg or load_config()
    upd = active_cfg.get("modules", {}).get("updates", {})
    current = current_plugin_version()
    if os.environ.get("FASERF_DISABLE_UPDATE_CHECK") == "1":
        return {"ok": True, "enabled": False, "suppressed": True, "current": current, "update_available": False}
    if not force and not bool(upd.get("enabled", False)):
        return {"ok": True, "enabled": False, "current": current, "update_available": False}

    repo = str(upd.get("repo") or "FaserF/repo-template").strip()
    interval_s = max(3600, int(upd.get("check_interval_hours") or 24) * 3600)
    skipped = str(upd.get("skipped_version") or "").strip().lstrip("v")
    now = time.time() if now_ts is None else float(now_ts)
    cache = _load_cache()
    cached_ts = float(cache.get("checked_at") or 0)
    cached_latest = str(cache.get("latest") or "").strip().lstrip("v")

    if not force and cached_ts > 0 and (now - cached_ts) < interval_s and cache.get("repo") == repo:
        latest = cached_latest
        from_cache = True
    else:
        latest = str((probe_fn or _probe_latest_tag)(repo) or "").strip().lstrip("v")
        from_cache = False
        _save_cache({"repo": repo, "latest": latest, "checked_at": now})

    available = bool(latest and is_newer_version(latest, current) and latest != skipped)
    return {
        "ok": True,
        "enabled": bool(upd.get("enabled", False)),
        "repo": repo,
        "current": current,
        "latest": latest or current,
        "skipped_version": skipped,
        "from_cache": from_cache,
        "update_available": available,
    }


def set_update_alerts(enabled: bool, *, skip_version: str = "") -> dict[str, Any]:
    """Enable/disable opt-in update checks or record a skipped version."""
    cfg = load_config(include_env=False)
    upd = cfg.setdefault("modules", {}).setdefault("updates", {})
    upd["enabled"] = bool(enabled)
    if skip_version:
        upd["skipped_version"] = skip_version.strip().lstrip("v")
    save_config(cfg)
    return {"ok": True, "updates": upd}

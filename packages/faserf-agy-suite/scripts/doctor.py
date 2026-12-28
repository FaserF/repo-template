"""Live connectivity diagnostics ('doctor') for faserf-agy-suite backends."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Any

from auth_manager import get_service_token, redacted_status
from config_store import LEGACY_PLUGINS, load_config
from fleet_client import fleet_status
from issue_reporter_service import get_issue_reporter_status
from ssh_client import discover_ssh_hosts, get_ssh_settings
from suite_logger import get_logging_stats


def _probe_http(url: str, *, headers: dict[str, str] | None = None, method: str = "GET", body: dict[str, Any] | None = None, timeout: float = 4.0) -> dict[str, Any]:
    t0 = time.monotonic()
    hdrs = {"Accept": "application/json", "User-Agent": "faserf-agy-suite/1.4.0"}
    if headers:
        hdrs.update(headers)
    data = None
    if body is not None:
        data = json.dumps(body).encode("utf-8")
        hdrs["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=hdrs, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            ms = int((time.monotonic() - t0) * 1000)
            return {"ok": 200 <= resp.status < 400, "http_status": resp.status, "latency_ms": ms}
    except urllib.error.HTTPError as exc:
        ms = int((time.monotonic() - t0) * 1000)
        return {"ok": False, "http_status": exc.code, "latency_ms": ms, "error": f"HTTP {exc.code}"}
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        ms = int((time.monotonic() - t0) * 1000)
        return {"ok": False, "http_status": 0, "latency_ms": ms, "error": str(exc)[:120]}


def run_doctor(*, timeout: float = 4.0) -> dict[str, Any]:
    """Check live health across MCPHub, OmniRoute, Paseo, OIDC, Fleet, and SSH."""
    cfg = load_config()
    svc = cfg.get("services") or {}
    checks: dict[str, dict[str, Any]] = {}

    def _check_mcphub() -> dict[str, Any]:
        mcphub_url = str(svc.get("mcphub_url") or "").strip()
        if not mcphub_url:
            return {"ok": False, "error": "not_configured"}
        hdrs = {"Accept": "application/json, text/event-stream"}
        tok = get_service_token("mcphub")
        if tok:
            hdrs["Authorization"] = f"Bearer {tok}"
        return _probe_http(
            mcphub_url,
            headers=hdrs,
            method="POST",
            body={
                "jsonrpc": "2.0",
                "id": 1,
                "method": "initialize",
                "params": {
                    "protocolVersion": "2025-11-25",
                    "capabilities": {},
                    "clientInfo": {"name": "faserf-agy-suite-doctor", "version": "1.4.0"},
                },
            },
            timeout=timeout,
        )

    def _check_omniroute() -> dict[str, Any]:
        omni_url = str(svc.get("omniroute_url") or "").strip().rstrip("/")
        if not omni_url:
            return {"ok": False, "error": "not_configured"}
        base = omni_url if omni_url.endswith("/v1") else f"{omni_url}/v1"
        hdrs = {}
        tok = get_service_token("omniroute")
        if tok:
            hdrs["Authorization"] = f"Bearer {tok}"
        return _probe_http(f"{base}/models", headers=hdrs, timeout=max(timeout, 6.0))

    def _check_paseo() -> dict[str, Any]:
        paseo_url = str(svc.get("paseo_url") or "").strip().rstrip("/")
        if not paseo_url:
            return {"ok": False, "error": "not_configured"}
        hdrs = {}
        tok = get_service_token("paseo")
        if tok:
            hdrs["Authorization"] = f"Bearer {tok}"
        res = _probe_http(f"{paseo_url}/api/health", headers=hdrs, timeout=timeout)
        if not res["ok"]:
            res = _probe_http(f"{paseo_url}/api/agents", headers=hdrs, timeout=timeout)
        return res

    def _check_oidc() -> dict[str, Any]:
        oidc_url = str(svc.get("oidc_issuer_url") or "").strip().rstrip("/")
        if not oidc_url:
            return {"ok": False, "error": "not_configured"}
        return _probe_http(f"{oidc_url}/.well-known/openid-configuration", timeout=timeout)

    def _check_fleet() -> dict[str, Any]:
        nodes = fleet_status(timeout=min(timeout, 3.0), cfg=cfg)
        online_nodes = sum(1 for n in nodes if n.get("online"))
        return {
            "ok": online_nodes > 0,
            "online": online_nodes,
            "total": len(nodes),
            "transport": nodes[0].get("transport", "http") if nodes else "none",
            "nodes": [{"name": n["name"], "online": n["online"], "detail": n["detail"]} for n in nodes],
        }

    def _check_gh_cli() -> dict[str, Any]:
        gh_path = shutil.which("gh") or ""
        sys_gh = "/usr/bin/gh" if Path("/usr/bin/gh").is_file() else ""
        if not gh_path and not sys_gh:
            return {"ok": False, "installed": False, "error": "gh_not_found"}

        def _auth_ok(binary: str) -> bool:
            try:
                res = subprocess.run([binary, "auth", "status"], capture_output=True, text=True, timeout=5, check=False)
                return res.returncode == 0
            except (OSError, subprocess.TimeoutExpired):
                return False

        shim = "plugin_cli_shims" in gh_path
        gh_ok = bool(gh_path) and _auth_ok(gh_path)
        if shim and not gh_ok and sys_gh and _auth_ok(sys_gh):
            return {
                "ok": False,
                "installed": True,
                "shim_detected": True,
                "path": gh_path,
                "fallback": sys_gh,
                "hint": "Use /usr/bin/gh directly (plugin gh shim lacks auth)",
            }
        return {"ok": gh_ok, "installed": True, "shim_detected": shim, "path": gh_path or sys_gh}

    probe_fns = {
        "mcphub": _check_mcphub,
        "omniroute": _check_omniroute,
        "paseo": _check_paseo,
        "oidc": _check_oidc,
        "fleet": _check_fleet,
        "gh_cli": _check_gh_cli,
    }
    with ThreadPoolExecutor(max_workers=5) as pool:
        futs = {name: pool.submit(fn) for name, fn in probe_fns.items()}
        for name, fut in futs.items():
            checks[name] = fut.result()

    ssh_hosts = discover_ssh_hosts()
    ssh_cfg = get_ssh_settings(cfg)
    checks["ssh"] = {
        "ok": len(ssh_hosts) > 0,
        "count": len(ssh_hosts),
        "prefer_transport": str(cfg.get("modules", {}).get("fleet", {}).get("prefer_transport") or "mcphub-first"),
        "connect_timeout_s": ssh_cfg["connect_timeout_s"],
        "retries": ssh_cfg["retries"],
        "fallback_hosts_configured": sum(1 for h in ssh_hosts if h.get("fallback_hosts")),
        "mcphub_tools_configured": sum(1 for h in ssh_hosts if h.get("mcphub_tool")),
    }
    checks["logging"] = get_logging_stats()
    ir = get_issue_reporter_status()
    checks["issue_reporter"] = {
        "ok": (not ir["enabled"]) or ir["auth"]["authenticated"] or ir["mode"] == "preview",
        "enabled": ir["enabled"],
        "mode": ir["mode"],
        "repo": ir["repo"],
        "gh_authenticated": ir["auth"]["authenticated"],
        "auth_source": ir["auth"]["source"],
        "drafts_count": ir["drafts_count"],
        "outbox_count": ir["outbox_count"],
    }
    tkr_bin = shutil.which("tkr")
    checks["tokrim"] = {
        "ok": tkr_bin is not None,
        "installed": tkr_bin is not None,
        "path": tkr_bin or "",
    }
    try:
        from host_topology import detect_local_topology

        checks["host_topology"] = detect_local_topology()
    except OSError:
        checks["host_topology"] = {"ok": False}

    gemini_dir = Path(os.environ.get("AGY_GEMINI_DIR", "") or (Path.home() / ".gemini"))
    legacy_found: list[str] = []
    for base in (gemini_dir / "config" / "plugins", gemini_dir / "antigravity-cli" / "plugin_data"):
        for name in LEGACY_PLUGINS:
            target = base / name
            if target.exists():
                legacy_found.append(str(target))
    checks["legacy_plugins"] = {
        "ok": not legacy_found,
        "found": legacy_found,
        "warning": (
            f"Legacy plugin paths found: {', '.join(legacy_found)}. Remove them after migrating to faserf-agy-suite."
            if legacy_found
            else ""
        ),
    }

    return {
        "ok": all(v.get("ok") for k, v in checks.items() if k in ("mcphub", "omniroute", "oidc")),
        "checked_at": int(time.time()),
        "checks": checks,
        "auth": redacted_status(),
    }

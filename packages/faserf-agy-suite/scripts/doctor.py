"""Live connectivity diagnostics ('doctor') for faserf-agy-suite backends."""

from __future__ import annotations

import json
import time
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token, redacted_status
from config_store import load_config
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

    mcphub_url = str(svc.get("mcphub_url") or "").strip()
    if mcphub_url:
        hdrs = {"Accept": "application/json, text/event-stream"}
        tok = get_service_token("mcphub")
        if tok:
            hdrs["Authorization"] = f"Bearer {tok}"
        checks["mcphub"] = _probe_http(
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
    else:
        checks["mcphub"] = {"ok": False, "error": "not_configured"}

    omni_url = str(svc.get("omniroute_url") or "").strip().rstrip("/")
    if omni_url:
        base = omni_url if omni_url.endswith("/v1") else f"{omni_url}/v1"
        hdrs = {}
        tok = get_service_token("omniroute")
        if tok:
            hdrs["Authorization"] = f"Bearer {tok}"
        checks["omniroute"] = _probe_http(f"{base}/models", headers=hdrs, timeout=max(timeout, 6.0))
    else:
        checks["omniroute"] = {"ok": False, "error": "not_configured"}

    paseo_url = str(svc.get("paseo_url") or "").strip().rstrip("/")
    if paseo_url:
        hdrs = {}
        tok = get_service_token("paseo")
        if tok:
            hdrs["Authorization"] = f"Bearer {tok}"
        res = _probe_http(f"{paseo_url}/api/health", headers=hdrs, timeout=timeout)
        if not res["ok"]:
            res = _probe_http(f"{paseo_url}/api/agents", headers=hdrs, timeout=timeout)
        checks["paseo"] = res
    else:
        checks["paseo"] = {"ok": False, "error": "not_configured"}

    oidc_url = str(svc.get("oidc_issuer_url") or "").strip().rstrip("/")
    if oidc_url:
        checks["oidc"] = _probe_http(f"{oidc_url}/.well-known/openid-configuration", timeout=timeout)
    else:
        checks["oidc"] = {"ok": False, "error": "not_configured"}

    nodes = fleet_status(timeout=min(timeout, 3.0), cfg=cfg)
    online_nodes = sum(1 for n in nodes if n.get("online"))
    checks["fleet"] = {
        "ok": online_nodes > 0,
        "online": online_nodes,
        "total": len(nodes),
        "transport": nodes[0].get("transport", "http") if nodes else "none",
        "nodes": [{"name": n["name"], "online": n["online"], "detail": n["detail"]} for n in nodes],
    }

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

    return {
        "ok": all(v.get("ok") for k, v in checks.items() if k in ("mcphub", "omniroute", "oidc")),
        "checked_at": int(time.time()),
        "checks": checks,
        "auth": redacted_status(),
    }

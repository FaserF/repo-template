"""Non-destructive live selftest for hybrid /fswarm decisions and external backends."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import threading
import time
from pathlib import Path
from typing import Any

from config_store import gemini_dir, load_config
from fleet_client import a2a_call, fleet_status
from mcphub_proxy import call_mcphub_tool
from omniroute_client import chat_completion

_QUOTA_CACHE: dict[str, Any] = {"ts": 0.0, "pct": None}
_QUOTA_LOCK = threading.Lock()


def _extract_min_remaining_pct(payload: Any) -> float | None:
    if not isinstance(payload, dict):
        return None
    buckets = payload.get("buckets") or payload.get("data", {}).get("buckets") or []
    vals: list[float] = []
    if isinstance(buckets, list):
        for b in buckets:
            if not isinstance(b, dict):
                continue
            rem = b.get("remaining_fraction")
            if rem is None:
                rem = b.get("remainingFraction")
            if isinstance(rem, (int, float)) and not isinstance(rem, bool):
                vals.append(max(0.0, min(100.0, float(rem) * 100.0)))
    return min(vals) if vals else None


def probe_local_quota_pct() -> float | None:
    """Read local quota % from env override, context-tui disk cache, or agy usage CLI."""
    raw = os.environ.get("AGY_LOCAL_QUOTA_PCT", "").strip()
    if raw:
        try:
            return float(raw)
        except ValueError:
            return None
    now = time.monotonic()
    with _QUOTA_LOCK:
        if _QUOTA_CACHE["ts"] > 0 and (now - float(_QUOTA_CACHE["ts"])) < 60.0:
            return _QUOTA_CACHE["pct"]
    pct: float | None = None
    base = gemini_dir()
    for rel in (
        Path("antigravity") / "sidecar_data" / "live_quota_cache.json",
        Path("antigravity-cli") / "sidecar_data" / "live_quota_cache.json",
    ):
        cand = base / rel
        if cand.is_file() and (time.time() - cand.stat().st_mtime) < 600.0:
            try:
                pct = _extract_min_remaining_pct(json.loads(cand.read_text(encoding="utf-8")))
                if pct is not None:
                    break
            except (OSError, json.JSONDecodeError):
                continue
    if pct is None and (agy_bin := shutil.which("agy")):
        try:
            proc = subprocess.run([agy_bin, "usage", "--json"], capture_output=True, text=True, timeout=3, check=False)
            if proc.returncode == 0 and proc.stdout.strip():
                pct = _extract_min_remaining_pct(json.loads(proc.stdout))
        except (OSError, subprocess.SubprocessError, json.JSONDecodeError):
            pct = None
    with _QUOTA_LOCK:
        _QUOTA_CACHE["ts"] = now
        _QUOTA_CACHE["pct"] = pct
    return pct


def run_fswarm_selftest(*, cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Run non-destructive live verification across all /fswarm decisions and backends."""
    import fswarm_orchestrator as fo

    started = time.monotonic()
    active_cfg = cfg or load_config()
    checks: dict[str, dict[str, Any]] = {}

    m_hi = fo.resolve_execution_mode(active_cfg, local_quota_pct=80)
    m_lo = fo.resolve_execution_mode(active_cfg, local_quota_pct=10)
    relay_cfg = json.loads(json.dumps(active_cfg))
    relay_cfg["modules"]["relay"]["mode"] = "omniroute"
    m_rl = fo.resolve_execution_mode(relay_cfg, local_quota_pct=90)
    checks["mode_switch"] = {
        "ok": m_hi == "hybrid_native_swarm" and m_lo == "zero_host_dag" and m_rl == "zero_host_dag",
        "detail": f"{m_hi}/{m_lo}/{m_rl}",
    }

    fs_cfg = active_cfg.get("modules", {}).get("fswarm", {})
    p = fo.plan_fswarm(
        "Update HA addon manifest.json; Refactor alpha schema and captcha form; Audit infra container logs; Run GPU test on workstation",
        cfg=active_cfg,
        local_quota_pct=80,
    )
    by_id = {t["id"]: t for t in p["tasks"]}
    route_ok = (
        by_id["t1"]["domain"] == "ha"
        and by_id["t2"]["domain"] != "ha"
        and by_id["t3"]["domain"] == "infra"
        and by_id["t4"]["requires_approval"] is True
    )
    checks["domain_routing"] = {"ok": route_ok, "detail": {k: v["domain"] for k, v in by_id.items()}}

    gate = fo.dispatch_fswarm("Run CUDA test on workstation", cfg=active_cfg, approved=False, persist=False)
    checks["approval_gate"] = {"ok": gate["ok"] is False and gate["results"][0].get("blocked") == "approval_required"}

    no_ext_cfg = json.loads(json.dumps(active_cfg))
    no_ext_cfg["modules"]["fswarm"]["backends"] = {"agx": False, "omniroute": False, "paseo": False, "hermes": False, "remote_a2a": False}
    fb_res = fo.dispatch_fswarm("Check fallback honesty", cfg=no_ext_cfg, force_mode="zero_host_dag", persist=False)
    fb_item = fb_res["results"][0] if fb_res.get("results") else {}
    checks["local_flash_honesty"] = {
        "ok": fb_res["ok"] is False and fb_item.get("ok") is False and fb_item.get("needs_local_fallback") is True,
        "detail": f"ok={fb_item.get('ok')} needs_local={fb_item.get('needs_local_fallback')}",
    }

    from concurrent.futures import ThreadPoolExecutor

    fleet_tool = str(fs_cfg.get("fleet_status_tool") or "").strip()
    hermes_status_tool = str(fs_cfg.get("hermes_status_tool") or "").strip()

    def _check_mcp(key: str, tool: str, args: dict[str, Any]) -> tuple[str, dict[str, Any]]:
        if not tool:
            return key, {"ok": True, "detail": "skipped (not configured)"}
        res = call_mcphub_tool(tool, args, timeout_s=15)
        return key, {"ok": bool(res.get("ok")), "detail": "OK" if res.get("ok") else str(res.get("error"))[:160]}

    def _check_omni() -> tuple[str, dict[str, Any]]:
        try:
            reply = chat_completion("Reply with single word: OK", model="auto/fast", max_tokens=64, timeout=15)
            return "omniroute", {"ok": bool(reply), "detail": reply[:40]}
        except Exception as exc:
            return "omniroute", {"ok": False, "detail": str(exc)[:160]}

    def _check_a2a() -> tuple[str, dict[str, Any]]:
        nodes = fleet_status(timeout=6.0, cfg=active_cfg)
        max_load = float(active_cfg.get("modules", {}).get("fswarm", {}).get("max_load_ratio", 4.0))
        online_nodes: dict[str, str] = {}
        a2a_ok = False
        for n in nodes:
            if not n.get("online"):
                continue
            try:
                fo._check_node_headroom(n["name"], "coding", n, max_load_ratio=max_load)
                if n.get("transport") == "mcphub":
                    ok_n = bool(n.get("online")) and not bool(n.get("quota_exhausted"))
                    online_nodes[n["name"]] = str(n.get("detail") or "mcphub:online")
                else:
                    resp = a2a_call(n["url"], "agents/status", {}, timeout=6.0)
                    ok_n = bool((resp.get("result") or {}).get("ok"))
                    online_nodes[n["name"]] = "ok" if ok_n else "status_false"
                if ok_n:
                    a2a_ok = True
            except Exception as exc:
                online_nodes[n["name"]] = str(exc)[:80]
        return "remote_a2a", {"ok": a2a_ok, "detail": online_nodes}

    # Overlap independent OmniRoute HTTP check with sequential MCPHub probes to avoid saturating MCPHub.
    with ThreadPoolExecutor(max_workers=1) as pool:
        omni_fut = pool.submit(_check_omni)
        for key, tool, args in (
            ("mcphub_session", fleet_tool, {}),
            ("paseo_mcp", "paseo-list_hosts", {}),
            ("hermes_mcp", hermes_status_tool, {}),
            ("agx_mcp", str(fs_cfg.get("agx_status_tool") or "").strip(), {}),
        ):
            k, v = _check_mcp(key, tool, args)
            checks[k] = v
        k_a2a, v_a2a = _check_a2a()
        checks[k_a2a] = v_a2a
        k_omni, v_omni = omni_fut.result()
        checks[k_omni] = v_omni

    return {
        "ok": all(v.get("ok") for v in checks.values()),
        "checks": checks,
        "elapsed_ms": int((time.monotonic() - started) * 1000),
    }

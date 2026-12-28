"""Ultra subscription quota envelope, last-% pacing, and fleet account rotation."""

from __future__ import annotations

import json
import logging
import time
from typing import Any

from config_store import suite_data_dir
from host_topology import detect_local_topology
from unified_quota import collect_quota_overview, rotate_best_account

logger = logging.getLogger("faserf_agy_suite.autopilot_quota")
_FLEET_CACHE_NAME = "fleet_quota_cache.json"


def _parse_mcp_json(raw_result: Any) -> dict[str, Any]:
    if isinstance(raw_result, dict):
        if isinstance(raw_result.get("content"), list):
            for block in raw_result["content"]:
                if isinstance(block, dict) and isinstance(block.get("text"), str):
                    try:
                        parsed = json.loads(block["text"])
                        if isinstance(parsed, dict):
                            return parsed
                    except ValueError:
                        continue
        return raw_result
    return {}


def _persist_fleet_quota_cache(fleet_summary: dict[str, Any]) -> None:
    """Persist normalized MCPHub fleet quota snapshot for offline/timeout fallback."""
    accounts = fleet_summary.get("accounts") if isinstance(fleet_summary.get("accounts"), list) else []
    if not accounts:
        return
    nodes = fleet_summary.get("nodes") if isinstance(fleet_summary.get("nodes"), list) else []
    active_emails = {
        str(n.get("active_account") or "").strip().lower()
        for n in nodes
        if isinstance(n, dict) and n.get("active_account")
    }
    norm_accounts: list[dict[str, Any]] = []
    for a in accounts:
        if not isinstance(a, dict):
            continue
        email = str(a.get("email") or "").strip()
        if not email:
            continue
        norm_accounts.append({
            "email": email,
            "remaining_pct": a.get("gemini_5h_remaining_pct"),
            "gemini_5h_remaining_pct": a.get("gemini_5h_remaining_pct"),
            "weekly_remaining_pct": a.get("gemini_weekly_remaining_pct"),
            "gemini_weekly_remaining_pct": a.get("gemini_weekly_remaining_pct"),
            "is_active": email.lower() in active_emails,
            "tos_blocked": not bool(a.get("tos_healthy", True)),
            "tos_healthy": bool(a.get("tos_healthy", True)),
            "quota_exhausted": bool(a.get("quota_exhausted", False)),
            "used_on_nodes": list(a.get("used_on_nodes") or []),
            "reset_5h_iso": a.get("reset_5h_iso"),
            "reset_5h_minutes": a.get("reset_5h_minutes"),
            "plan_tier": a.get("tier") or a.get("plan_tier"),
        })
    if not norm_accounts:
        return
    try:
        cache_path = suite_data_dir() / _FLEET_CACHE_NAME
        cache_path.parent.mkdir(parents=True, exist_ok=True)
        payload = {"ts": int(time.time()), "accounts": norm_accounts, "nodes": nodes}
        tmp = cache_path.with_suffix(".json.tmp")
        tmp.write_text(json.dumps(payload, ensure_ascii=False) + "\n", encoding="utf-8")
        tmp.replace(cache_path)
    except OSError as exc:
        logger.debug("Fleet quota cache persist skipped: %s", exc)


def _read_fleet_quota_cache(max_age_s: int = 1800) -> dict[str, Any]:
    """Read cached MCPHub fleet quota snapshot when within `max_age_s`."""
    try:
        cache_path = suite_data_dir() / _FLEET_CACHE_NAME
        if not cache_path.is_file():
            return {}
        data = json.loads(cache_path.read_text(encoding="utf-8"))
        if not isinstance(data, dict):
            return {}
        if time.time() - float(data.get("ts") or 0) > max_age_s:
            return {}
        return data if isinstance(data.get("accounts"), list) and data["accounts"] else {}
    except (OSError, ValueError, TypeError) as exc:
        logger.debug("Fleet quota cache read skipped: %s", exc)
        return {}


def _fetch_fleet_quota_summary(timeout_s: float = 5.0) -> dict[str, Any]:
    try:
        from mcphub_proxy import call_mcphub_tool

        res = call_mcphub_tool("agy-fleet-agy_fleet_quota_summary", {}, timeout_s=int(max(1.0, timeout_s)))
        if res.get("ok"):
            parsed = _parse_mcp_json(res.get("result"))
            if parsed:
                _persist_fleet_quota_cache(parsed)
            return parsed
    except (OSError, ValueError, RuntimeError) as exc:
        logger.debug("MCPHub agy-fleet quota summary skipped: %s", exc)
    return {}


def _extract_active_node_info(
    fleet_summary: dict[str, Any],
    target_node: str,
) -> tuple[dict[str, Any] | None, list[dict[str, Any]]]:
    accounts = fleet_summary.get("accounts") if isinstance(fleet_summary.get("accounts"), list) else []
    nodes = fleet_summary.get("nodes") if isinstance(fleet_summary.get("nodes"), list) else []
    needle = (target_node or "").strip().lower()

    active_email = ""
    for n in nodes:
        if not isinstance(n, dict):
            continue
        nid = str(n.get("node") or n.get("name") or "").lower()
        if needle and (nid == needle or needle in nid):
            active_email = str(n.get("active_account") or "").strip().lower()
            break

    active_acct: dict[str, Any] | None = None
    ready: list[dict[str, Any]] = []
    for a in accounts:
        if not isinstance(a, dict):
            continue
        email = str(a.get("email") or "").strip()
        if not email:
            continue
        pct_5h = a.get("gemini_5h_remaining_pct")
        pct_wk = a.get("gemini_weekly_remaining_pct")
        vals = [float(v) for v in (pct_5h, pct_wk) if isinstance(v, (int, float))]
        eff_pct = min(vals) if vals else 0.0
        entry = {
            "email": email,
            "remaining_pct": round(eff_pct, 1),
            "gemini_5h_pct": float(pct_5h) if isinstance(pct_5h, (int, float)) else None,
            "gemini_weekly_pct": float(pct_wk) if isinstance(pct_wk, (int, float)) else None,
            "reset_5h_iso": a.get("reset_5h_iso"),
            "reset_5h_minutes": a.get("reset_5h_minutes"),
            "plan_tier": a.get("tier") or a.get("plan_tier"),
            "tos_healthy": bool(a.get("tos_healthy", True)),
            "quota_exhausted": bool(a.get("quota_exhausted", False)),
            "used_on_nodes": list(a.get("used_on_nodes") or []),
            "ready_at_iso": a.get("ready_at_iso"),
            "ready_in_minutes": a.get("ready_in_minutes"),
        }
        if active_email and email.lower() == active_email:
            active_acct = entry
        if entry["tos_healthy"] and not entry["quota_exhausted"] and eff_pct > 1.0:
            ready.append(entry)

    ready.sort(key=lambda x: x["remaining_pct"], reverse=True)
    if active_acct is None and ready:
        active_acct = ready[0]
    return active_acct, ready


def classify_quota_band(
    remaining_pct: float | None,
    *,
    mode: str = "full",
    burn_floor_pct: float = 1.0,
    quota_exhausted: bool = False,
) -> dict[str, Any]:
    """Compute wave sizing, fswarm mode, and action for remaining Ultra subscription %."""
    floor = max(0.5, min(15.0, float(burn_floor_pct)))
    if quota_exhausted or (remaining_pct is not None and remaining_pct <= floor):
        return {
            "band": "zero_host_or_rotate",
            "max_files_per_wave": 2 if mode == "full" else 0,
            "fswarm_mode": "zero_host_dag",
            "external_offload_target_pct": 100,
            "recommended_action": "drain_complete" if mode == "drain" else "switch_account_or_zero_host",
            "paid_credit_burn_allowed": False,
        }
    if remaining_pct is None:
        return {"band": "focused_waves", "max_files_per_wave": 4, "fswarm_mode": "hybrid", "external_offload_target_pct": 70, "recommended_action": "continue_host", "paid_credit_burn_allowed": False}
    if remaining_pct > 20.0:
        return {"band": "full_throttle", "max_files_per_wave": 8, "fswarm_mode": "hybrid", "external_offload_target_pct": 55, "recommended_action": "continue_host", "paid_credit_burn_allowed": False}
    if remaining_pct > 6.0:
        return {"band": "focused_waves", "max_files_per_wave": 4, "fswarm_mode": "hybrid", "external_offload_target_pct": 75, "recommended_action": "continue_host", "paid_credit_burn_allowed": False}
    return {"band": "topic_closing", "max_files_per_wave": 2, "fswarm_mode": "hybrid", "external_offload_target_pct": 90, "recommended_action": "close_topic_fast", "paid_credit_burn_allowed": False}


def evaluate_quota_envelope(
    *,
    mode: str = "full",
    burn_floor_pct: float = 1.0,
    self_node: str = "",
    fleet_summary: dict[str, Any] | None = None,
    local_overview: dict[str, Any] | None = None,
    fallback_quota: dict[str, Any] | None = None,
    timeout_s: float = 5.0,
) -> dict[str, Any]:
    """Evaluate active Ultra quota envelope across local cache + MCPHub agy-fleet."""
    topo = detect_local_topology()
    node = self_node or str(topo.get("agy_node") or topo.get("self_node") or topo.get("node") or "")
    fleet = fleet_summary if fleet_summary is not None else _fetch_fleet_quota_summary(timeout_s=timeout_s)
    local = local_overview if local_overview is not None else collect_quota_overview(timeout=min(4.0, timeout_s))

    floor = max(0.5, min(15.0, float(burn_floor_pct)))
    used_fleet_cache = False
    if not fleet and not local.get("accounts"):
        cached_fleet = _read_fleet_quota_cache()
        if cached_fleet:
            fleet = cached_fleet
            used_fleet_cache = True
    active_acct, ready_accounts = _extract_active_node_info(fleet, node) if fleet else (None, [])
    if active_acct is not None:
        rem_pct: float | None = active_acct["remaining_pct"]
        exhausted, reset_iso, reset_min, plan_tier = bool(active_acct["quota_exhausted"]), active_acct.get("reset_5h_iso"), active_acct.get("reset_5h_minutes"), active_acct.get("plan_tier")
        source, active_email = ("fleet_quota_cache" if used_fleet_cache else "agy_fleet_mcphub"), active_acct["email"]
    else:
        rem_pct = local.get("lowest_active_pct")
        if rem_pct is None:
            rem_pct = local.get("best_available_pct")
        exhausted, reset_iso, reset_min, plan_tier = (rem_pct is not None and float(rem_pct) <= 0.0), None, None, None
        source, active_email = "unified_quota_local", ""
        for a in local.get("accounts") or []:
            if not isinstance(a, dict):
                continue
            email = str(a.get("email") or "").strip()
            if email and not a.get("tos_blocked") and float(a.get("effective_pct") or 0.0) > floor:
                ready_accounts.append({"email": email, "remaining_pct": float(a["effective_pct"]), "tos_healthy": True, "quota_exhausted": False})
        if rem_pct is None and isinstance(fallback_quota, dict) and fallback_quota.get("remaining_pct") is not None:
            rem_pct = float(fallback_quota["remaining_pct"])
            exhausted = bool(fallback_quota.get("quota_exhausted", False))
            reset_iso = fallback_quota.get("reset_5h_iso")
            reset_min = fallback_quota.get("reset_5h_minutes")
            plan_tier = fallback_quota.get("plan_tier")
            active_email = str(fallback_quota.get("active_account") or "")
            source = "cached_fallback"
            if not ready_accounts and isinstance(fallback_quota.get("ready_accounts"), list):
                ready_accounts = list(fallback_quota["ready_accounts"])

    policy = classify_quota_band(rem_pct, mode=mode, burn_floor_pct=burn_floor_pct, quota_exhausted=exhausted)
    return {
        "self_node": node, "source": source, "active_account": active_email, "remaining_pct": rem_pct,
        "quota_exhausted": exhausted, "reset_5h_iso": reset_iso, "reset_5h_minutes": reset_min,
        "plan_tier": plan_tier, "ready_accounts_count": len(ready_accounts),
        "ready_accounts": ready_accounts[:8], "relay_mode": local.get("relay_mode", "off"), **policy,
    }


def try_fleet_account_rotation(
    self_node: str,
    ready_accounts: list[dict[str, Any]],
    *,
    current_email: str = "",
) -> dict[str, Any]:
    candidates = [
        a for a in ready_accounts
        if a.get("tos_healthy", True) and not a.get("quota_exhausted", False)
        and float(a.get("remaining_pct") or 0.0) > 10.0
        and str(a.get("email") or "").lower() != current_email.lower()
    ]
    candidates.sort(key=lambda x: float(x.get("remaining_pct") or 0.0), reverse=True)
    if candidates:
        target = candidates[0]
        try:
            from mcphub_proxy import call_mcphub_tool

            res = call_mcphub_tool("agy-fleet-agy_fleet_switch_account", {"account_email": target["email"], "node": self_node or "all", "auto_resume": False}, timeout_s=15)
            if res.get("ok"):
                return {"ok": True, "method": "agy_fleet_mcphub", "switched_to": target["email"], "remaining_pct": target["remaining_pct"]}
        except (OSError, ValueError, RuntimeError) as exc:
            logger.debug("MCPHub account switch failed: %s", exc)
    fallback = rotate_best_account(self_node or None) if self_node else {"ok": False, "error": "no_ready_account"}
    return {"ok": bool(fallback.get("ok")), "method": "local_rotate", "detail": fallback}

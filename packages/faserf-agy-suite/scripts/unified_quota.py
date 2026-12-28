"""Unified AGY + OmniRoute + QuotaNap quota aggregation, smart ranking, and alert evaluation."""

from __future__ import annotations

import json
import logging
import os
import time
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

from agy_node_client import (
    list_accounts_quotas,
    load_agy_nodes,
    quotanap_status,
    rotate_account,
)
from config_store import (
    get_telegram_control_config,
    load_config,
    save_config,
    set_dotted_value,
    suite_data_dir,
)
from omniroute_client import _api_key, _base_url

logger = logging.getLogger("faserf_agy_suite.unified_quota")


def _read_local_quota_cache() -> dict[str, Any]:
    """Read optional local live_quota_cache.json or fresh fleet_quota_cache.json if present."""
    candidates = [
        (
            Path(os.environ["AGY_QUOTA_CACHE_FILE"]).expanduser()
            if os.environ.get("AGY_QUOTA_CACHE_FILE", "").strip()
            else None,
            0,
        ),
        (Path.home() / ".gemini" / "antigravity-cli" / "live_quota_cache.json", 0),
        (Path.home() / ".gemini" / "live_quota_cache.json", 0),
        (suite_data_dir() / "fleet_quota_cache.json", 1800),
    ]
    for path, max_age_s in candidates:
        if path and path.is_file():
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
                if not isinstance(data, dict):
                    continue
                if max_age_s > 0 and (time.time() - float(data.get("ts") or 0)) > max_age_s:
                    continue
                return {"ok": True, "source": str(path), "data": data}
            except (OSError, json.JSONDecodeError, ValueError, TypeError):
                continue
    return {"ok": False, "source": "", "data": {}}


def _probe_omniroute_quota(*, timeout: float = 8.0) -> dict[str, Any]:
    """Query OmniRoute usage/health endpoint without failing hard when unavailable."""
    try:
        base = _base_url().rstrip("/")
        root = base[:-3] if base.endswith("/v1") else base
        token = _api_key()
        headers = {"Accept": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        for path in ("/api/v1/usage", "/api/health"):
            req = urllib.request.Request(f"{root}{path}", headers=headers, method="GET")
            try:
                with urllib.request.urlopen(req, timeout=timeout) as resp:
                    raw = resp.read().decode("utf-8", errors="replace")
                    body = json.loads(raw) if raw.strip() else {}
                    return {"ok": True, "endpoint": path, "data": body if isinstance(body, dict) else {}}
            except urllib.error.HTTPError as exc:
                if exc.code == 404:
                    continue
                return {"ok": False, "endpoint": path, "status_code": exc.code, "error": f"HTTP {exc.code}"}
            except (urllib.error.URLError, TimeoutError, OSError) as exc:
                return {"ok": False, "endpoint": path, "error": str(exc)}
    except Exception as exc:
        logger.debug("OmniRoute quota probe failed: %s", exc)
        return {"ok": False, "error": str(exc)}
    return {"ok": False, "error": "unreachable"}


def _extract_pct(account: dict[str, Any], *keys: str) -> float | None:
    for key in keys:
        val = account.get(key)
        if isinstance(val, (int, float)):
            return float(val)
    return None


def rank_accounts(accounts: list[dict[str, Any]]) -> list[dict[str, Any]]:
    """Rank accounts highest remaining quota first, skipping ToS-blocked or exhausted accounts."""
    scored: list[dict[str, Any]] = []
    for raw in accounts:
        if not isinstance(raw, dict):
            continue
        email = str(raw.get("email") or raw.get("id") or raw.get("label") or "").strip()
        if not email:
            continue
        pct_5h = _extract_pct(raw, "remaining_pct", "quota_5h_pct", "five_hour_pct", "quota_pct")
        pct_week = _extract_pct(raw, "weekly_remaining_pct", "quota_weekly_pct", "weekly_pct")
        tos_blocked = bool(raw.get("tos_blocked") or raw.get("banned") or raw.get("auth_required"))
        effective_pct = (
            min(p for p in (pct_5h, pct_week) if p is not None)
            if any(p is not None for p in (pct_5h, pct_week))
            else 50.0
        )
        score = -1000.0 if tos_blocked else effective_pct
        if raw.get("is_active") or raw.get("active"):
            score += 0.1
        scored.append({
            "email": email,
            "family_group": str(raw.get("family_group") or raw.get("group") or "default"),
            "quota_5h_pct": pct_5h,
            "quota_weekly_pct": pct_week,
            "effective_pct": round(effective_pct, 1),
            "tos_blocked": tos_blocked,
            "active": bool(raw.get("is_active") or raw.get("active")),
            "score": round(score, 2),
        })
    scored.sort(key=lambda item: item["score"], reverse=True)
    return scored


def collect_quota_overview(*, timeout: float = 8.0) -> dict[str, Any]:
    """Aggregate AGY nodes, local cache, OmniRoute, QuotaNap, and relay mode."""
    cfg = load_config()
    tg_cfg = get_telegram_control_config()
    relay_mode = str(cfg.get("modules", {}).get("relay", {}).get("mode") or "off")
    threshold = int(tg_cfg.get("auto_relay_threshold_pct", 15))

    nodes_out: list[dict[str, Any]] = []
    all_accounts: list[dict[str, Any]] = []
    quotanap_out: dict[str, Any] = {}

    for node in load_agy_nodes():
        name = node["name"]
        res = list_accounts_quotas(name, timeout=timeout)
        accts = res.get("accounts") if isinstance(res.get("accounts"), list) else []
        for a in accts:
            if isinstance(a, dict):
                all_accounts.append({**a, "node": name})
        nodes_out.append({
            "name": name,
            "ok": bool(res.get("ok")),
            "accounts_count": len(accts),
            "error": "" if res.get("ok") else str(res.get("error") or ""),
        })
        if not quotanap_out:
            qn = quotanap_status(name, timeout=timeout)
            if qn.get("ok"):
                quotanap_out = {"node": name, **{k: v for k, v in qn.items() if k != "node"}}

    local_cache = _read_local_quota_cache()
    if not all_accounts and local_cache.get("ok"):
        cached_accts = local_cache["data"].get("accounts")
        if isinstance(cached_accts, list):
            all_accounts.extend(a for a in cached_accts if isinstance(a, dict))

    ranked = rank_accounts(all_accounts)
    active_acct = next((a for a in ranked if a["active"]), ranked[0] if ranked else None)
    lowest_pct = active_acct["effective_pct"] if active_acct else None
    best_pct = ranked[0]["effective_pct"] if ranked else None
    omniroute = _probe_omniroute_quota(timeout=timeout)

    return {
        "ts": int(time.time()),
        "relay_mode": relay_mode,
        "auto_relay_threshold_pct": threshold,
        "low_quota_active": (best_pct is not None and best_pct < threshold),
        "lowest_active_pct": lowest_pct,
        "best_available_pct": best_pct,
        "accounts": ranked,
        "nodes": nodes_out,
        "omniroute": omniroute,
        "quotanap": quotanap_out,
        "local_cache_used": bool(local_cache.get("ok") and not any(n["accounts_count"] for n in nodes_out)),
    }


def rotate_best_account(node: str | None = None) -> dict[str, Any]:
    """Rotate AGY node to best ranked account via /api/accounts/rotate."""
    return rotate_account(node)


def evaluate_quota_alerts(
    snapshot: dict[str, Any],
    tg_cfg: dict[str, Any],
    prev_state: dict[str, Any] | None = None,
) -> tuple[list[dict[str, Any]], dict[str, Any]]:
    """Compute state-transition quota alerts and optional auto-relay recommendation."""
    prev = dict(prev_state or {})
    alerts_cfg = tg_cfg.get("proactive_alerts") or {}
    warn_pct = int(tg_cfg.get("quota_warn_pct", 20))
    crit_pct = int(tg_cfg.get("quota_critical_pct", 10))
    relay_pct = int(tg_cfg.get("auto_relay_threshold_pct", 15))
    pct = snapshot.get("best_available_pct")
    if pct is None:
        return [], prev

    pct_f = float(pct)
    if pct_f <= 0:
        band = "exhausted"
    elif pct_f <= crit_pct:
        band = "critical"
    elif pct_f <= warn_pct:
        band = "warn"
    else:
        band = "ok"

    prev_band = str(prev.get("band") or "ok")
    events: list[dict[str, Any]] = []

    if band != prev_band:
        if band == "exhausted" and alerts_cfg.get("quota_exhausted", True):
            events.append({"kind": "quota_exhausted", "pct": pct_f, "band": band})
        elif band in {"critical", "warn"} and alerts_cfg.get("quota_low", True):
            events.append({"kind": "quota_low", "pct": pct_f, "band": band})
        elif band == "ok" and prev_band in {"warn", "critical", "exhausted"} and alerts_cfg.get("quota_reset", True):
            events.append({"kind": "quota_reset", "pct": pct_f, "band": band})

    relay_action: str | None = None
    if pct_f < relay_pct and snapshot.get("relay_mode") == "off":
        relay_action = "omniroute"
    elif pct_f >= max(warn_pct, relay_pct + 5) and prev.get("auto_relayed") and snapshot.get("relay_mode") != "off":
        relay_action = "off"

    if relay_action:
        events.append({"kind": "auto_relay", "target_mode": relay_action, "pct": pct_f})

    new_state = {
        "band": band,
        "last_pct": pct_f,
        "auto_relayed": (relay_action == "omniroute") or (bool(prev.get("auto_relayed")) and relay_action != "off"),
    }
    return events, new_state


def set_relay_mode(mode: str) -> dict[str, Any]:
    """Persist modules.relay.mode safely."""
    clean = str(mode).strip().lower()
    if clean not in {"off", "omniroute", "paseo", "agx"}:
        raise ValueError(f"Invalid relay mode: {mode!r}")
    cfg = load_config(include_env=False)
    set_dotted_value(cfg, "modules.relay.mode", clean)
    save_config(cfg)
    return {"ok": True, "relay_mode": clean}

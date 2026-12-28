"""FastAPI dashboard & webhook router mounted by Hermes at /api/plugins/faserf-agy-suite/."""

from __future__ import annotations

import hashlib
import hmac
import json
import logging
import os
import sys
import time
from pathlib import Path
from typing import Any

from fastapi import APIRouter, HTTPException, Request

_SCRIPTS_DIR = str(Path(__file__).resolve().parent.parent / "scripts")
if _SCRIPTS_DIR not in sys.path:
    sys.path.insert(0, _SCRIPTS_DIR)

from aegisbot_bridge import asend_card, render_approval_card  # noqa: E402
from agy_node_client import all_nodes_status, resume_session, stop_node, wake_node  # noqa: E402
from config_store import (  # noqa: E402
    get_telegram_control_config,
    load_config,
    save_config,
    set_dotted_value,
)
from hermes_tools import dispatch_approval_resolution  # noqa: E402
from hermes_watchers import handle_paseo_event  # noqa: E402
from unified_approvals import ApprovalLedger  # noqa: E402
from unified_quota import collect_quota_overview, rotate_best_account, set_relay_mode  # noqa: E402

router = APIRouter()
logger = logging.getLogger("faserf_agy_suite.plugin_api")
_LEDGER: ApprovalLedger | None = None
_SEEN_EVENT_IDS: dict[str, float] = {}
_SAFE_ERROR_MAP = {
    "approval_required": "approval_required",
    "No wake_tool configured for this node.": "No wake_tool configured for this node.",
}


def _sanitize_api_result(result: dict[str, Any]) -> dict[str, Any]:
    """Log raw upstream/exception errors server-side and return static safe messages."""
    out = dict(result)
    if out.get("error"):
        raw_err = str(out["error"])
        safe_err = _SAFE_ERROR_MAP.get(raw_err)
        if safe_err is None:
            logger.warning(
                "API upstream error (node=%s, status=%s): %s",
                out.get("node", "-"),
                out.get("status_code", "-"),
                raw_err,
            )
            safe_err = "Upstream request failed"
        out["error"] = safe_err
    return out


def _get_ledger() -> ApprovalLedger:
    global _LEDGER
    if _LEDGER is None:
        _LEDGER = ApprovalLedger()
    return _LEDGER


def _verify_hmac(raw_body: bytes, sig_header: str, secret: str) -> bool:
    if not secret:
        return True
    if not sig_header:
        return False
    expected = "sha256=" + hmac.new(secret.encode("utf-8"), raw_body, hashlib.sha256).hexdigest()
    return hmac.compare_digest(expected, sig_header.strip())


def _dedup_event(event_id: str, ttl_s: float = 3600.0) -> bool:
    if not event_id:
        return True
    now = time.time()
    expired = [k for k, ts in _SEEN_EVENT_IDS.items() if now - ts > ttl_s]
    for k in expired:
        _SEEN_EVENT_IDS.pop(k, None)
    if event_id in _SEEN_EVENT_IDS:
        return False
    _SEEN_EVENT_IDS[event_id] = now
    return True


@router.get("/health")
async def health() -> dict[str, Any]:
    tg_cfg = get_telegram_control_config()
    return {
        "ok": True,
        "plugin": "faserf-agy-suite",
        "version": "1.7.0",
        "enabled": bool(tg_cfg.get("enabled", True)),
        "pending_approvals": len(_get_ledger().list_pending()),
    }


@router.get("/config")
async def get_config() -> dict[str, Any]:
    return {"ok": True, "telegram_control": get_telegram_control_config()}


@router.patch("/config")
async def patch_config(request: Request) -> dict[str, Any]:
    body = await request.json()
    if not isinstance(body, dict):
        raise HTTPException(status_code=400, detail="Expected JSON object")
    cfg = load_config(include_env=False)
    for k, v in body.items():
        set_dotted_value(cfg, f"modules.telegram_control.{k}", v)
    save_config(cfg)
    return {"ok": True, "telegram_control": get_telegram_control_config()}


@router.get("/quota")
async def get_quota() -> dict[str, Any]:
    return {"ok": True, **collect_quota_overview()}


@router.post("/quota/rotate")
async def post_quota_rotate(request: Request) -> dict[str, Any]:
    body = await request.json() if (await request.body()) else {}
    node = str(body.get("node") or "").strip() or None if isinstance(body, dict) else None
    return _sanitize_api_result(rotate_best_account(node))


@router.get("/relay")
async def get_relay() -> dict[str, Any]:
    mode = str(load_config().get("modules", {}).get("relay", {}).get("mode") or "off")
    return {"ok": True, "relay_mode": mode}


@router.post("/relay")
async def post_relay(request: Request) -> dict[str, Any]:
    body = await request.json()
    try:
        return set_relay_mode(str(body.get("mode") or "off"))
    except ValueError as exc:
        raise HTTPException(status_code=400, detail="Invalid relay mode") from exc


@router.get("/fleet")
async def get_fleet() -> dict[str, Any]:
    return {
        "ok": True,
        "agy_nodes": [_sanitize_api_result(n) for n in all_nodes_status(timeout=6.0)],
        "pending_approvals": len(_get_ledger().list_pending()),
    }


@router.post("/fleet/{node}/{action}")
async def post_fleet_action(node: str, action: str) -> dict[str, Any]:
    act = action.strip().lower()
    if act == "wake":
        return _sanitize_api_result(wake_node(node))
    if act == "stop":
        return _sanitize_api_result(stop_node(node))
    if act == "resume":
        return _sanitize_api_result(resume_session(node))
    if act == "rotate":
        return _sanitize_api_result(rotate_best_account(node))
    if act == "refresh":
        return {"ok": True, "agy_nodes": [_sanitize_api_result(n) for n in all_nodes_status(timeout=6.0)]}
    raise HTTPException(status_code=400, detail=f"Unsupported fleet action: {act}")


@router.get("/approvals")
async def get_approvals(source: str | None = None) -> dict[str, Any]:
    return {"ok": True, "approvals": _get_ledger().list_pending(source=source)}


@router.post("/approvals/{approval_id}/resolve")
async def post_resolve_approval(approval_id: str, request: Request) -> dict[str, Any]:
    body = await request.json()
    decision = str(body.get("decision") or "").strip().lower()
    reply_text = str(body.get("reply_text") or "")
    actor = str(body.get("actor") or "api")
    if decision not in {"allow", "deny", "reply"}:
        raise HTTPException(status_code=400, detail="decision must be allow, deny, or reply")
    ledger = _get_ledger()
    item = ledger.get(approval_id)
    if not item:
        raise HTTPException(status_code=404, detail="Approval not found")
    dispatch_res = _sanitize_api_result(dispatch_approval_resolution(item, decision, reply_text=reply_text))
    resolved = ledger.resolve(approval_id, decision, actor, reply_text=reply_text)
    return {"ok": resolved is not None, "approval": resolved, "dispatch": dispatch_res}


@router.post("/webhooks/agy")
async def webhook_agy(request: Request) -> dict[str, Any]:
    tg_cfg = get_telegram_control_config()
    if not tg_cfg.get("webhooks_enabled", True):
        return {"ok": True, "ignored": "webhooks_disabled"}
    raw = await request.body()
    secret_env = str(tg_cfg.get("webhook_secret_env") or "AGY_WEBHOOK_SECRET")
    secret = os.environ.get(secret_env, "").strip()
    if secret and not _verify_hmac(raw, request.headers.get("X-Agy-Signature", ""), secret):
        raise HTTPException(status_code=401, detail="Invalid X-Agy-Signature")
    payload = json.loads(raw.decode("utf-8")) if raw else {}
    event_id = str(payload.get("event_id") or "")
    if not _dedup_event(event_id):
        return {"ok": True, "dedup": True, "event_id": event_id}

    event = str(payload.get("event") or payload.get("type") or "")
    node = str(payload.get("node") or "agy")
    source_override = str(payload.get("source") or "").strip().lower()
    ledger = _get_ledger()
    alerts = tg_cfg.get("proactive_alerts") or {}

    if event in {"permission_request", "ask_question"} or source_override == "gaming_pc":
        src = source_override or ("agy_permission" if event == "permission_request" else "agy_question")
        is_gated = src in {"agy_permission", "gaming_pc", "guardian"}
        rec, created = ledger.create_or_dedup(
            source=src,
            dedup_key=f"{src}:{node}:{event_id or payload.get('request_id') or time.time()}",
            node=node,
            request_id=str(payload.get("request_id") or ""),
            title=str(payload.get("title") or event or src),
            prompt=str(payload.get("prompt") or payload.get("question") or payload.get("message") or ""),
            details=str(payload.get("details") or ""),
            idle_auto_reply_enabled=(not is_gated) and bool(tg_cfg.get("idle_auto_reply_enabled", True)),
            auto_reply_minutes=int(tg_cfg.get("idle_auto_reply_minutes", 20)),
            never_auto_approve_destructive=bool(tg_cfg.get("never_auto_approve_destructive", True)),
            extra_destructive_patterns=tg_cfg.get("extra_destructive_patterns"),
        )
        if created:
            title, body_html, kb, details = render_approval_card(rec, card_style=tg_cfg.get("card_style"))
            topic = str(tg_cfg.get("topic_infra") if src == "gaming_pc" else tg_cfg.get("topic_code") or "code")
            await asend_card(title, body_html, inline_keyboard=kb, expandable_details=details, topic=topic, tag=f"appr_{rec['approval_id']}")
        return {"ok": True, "approval_id": rec.get("approval_id"), "created": created}

    if event == "task_failed" and alerts.get("session_failed", True):
        await asend_card(f"❌ AGY Failed ({node})", str(payload.get("message") or payload.get("error") or "")[:600], topic=str(tg_cfg.get("topic_code") or "code"))
    elif event == "task_completed" and alerts.get("session_completed", True):
        await asend_card(f"✅ AGY Completed ({node})", str(payload.get("message") or payload.get("summary") or "")[:600], topic=str(tg_cfg.get("topic_code") or "code"))
    elif event == "account_switched":
        healthy_cnt = payload.get("healthy_accounts")
        is_last = bool(payload.get("is_last_account")) or (
            isinstance(healthy_cnt, int) and not isinstance(healthy_cnt, bool) and healthy_cnt <= 1
        )
        if not is_last:
            return {"ok": True, "event": event, "event_id": event_id, "suppressed": "non_urgent"}
        from_em = str(payload.get("from_email") or "unknown")
        to_em = str(payload.get("to_email") or payload.get("email") or "unknown")
        reason = str(payload.get("reason") or "switch")
        msg = str(payload.get("message") or f"{from_em} → {to_em} ({reason})")[:600]
        await asend_card(f"⚠️ AGY Last Account ({node})", msg, topic=str(tg_cfg.get("topic_infra") or "infra"))
    elif event in {"tos_alert", "quota_exhausted"}:
        await asend_card(f"📊 AGY {event} ({node})", str(payload.get("message") or payload.get("email") or "")[:600], topic=str(tg_cfg.get("topic_infra") or "infra"))
    return {"ok": True, "event": event, "event_id": event_id}


@router.post("/webhooks/paseo")
async def webhook_paseo(request: Request) -> dict[str, Any]:
    payload = await request.json()
    await handle_paseo_event(_get_ledger(), payload if isinstance(payload, dict) else {})
    return {"ok": True}


@router.post("/webhooks/ha")
async def webhook_ha(request: Request) -> dict[str, Any]:
    payload = await request.json()
    event_id = str(payload.get("event_id") or "")
    if not _dedup_event(event_id):
        return {"ok": True, "dedup": True}
    ev_type = str(payload.get("event_type") or "")
    if ev_type.startswith("paseo_"):
        await handle_paseo_event(_get_ledger(), payload)
    elif ev_type.startswith("agy_headless_"):
        tg_cfg = get_telegram_control_config()
        await asend_card(f"🏠 HA {ev_type}", str(payload.get("message") or json.dumps(payload)[:400]), topic=str(tg_cfg.get("topic_code") or "code"))
    return {"ok": True, "event_type": ev_type}

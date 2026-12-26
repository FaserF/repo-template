"""Telegram / AegisBot inline callback & ForceReply handlers for faserf-agy-suite."""

from __future__ import annotations

import html
import logging
import os
import re
from typing import Any

from aegisbot_bridge import (
    render_agy_status_card,
    render_fleet_card,
    render_paseo_card,
    render_quota_card,
)
from agy_node_client import (
    all_nodes_status,
    resume_session,
    rotate_account,
    stop_node,
    wake_node,
)
from config_store import get_telegram_control_config
from hermes_tools import dispatch_approval_resolution
from paseo_client import (
    paseo_list,
    paseo_list_pending_permissions,
    paseo_status,
    paseo_stop,
)
from unified_approvals import ApprovalLedger, generate_safe_omniroute_reply
from unified_quota import collect_quota_overview, rotate_best_account, set_relay_mode

logger = logging.getLogger("faserf_agy_suite.hermes_callbacks")

CALLBACK_PATTERN = re.compile(r"^(agy_ctrl|paseo_ctrl|quota_ctrl|fleet_ctrl|appr):")
_PENDING_FORCE_REPLIES: dict[tuple[str, int], str] = {}


def _allowed_user_ids() -> set[str]:
    ids: set[str] = set()
    for env_key in ("AEGISBOT_ALLOWED_USERS", "TELEGRAM_ALLOWED_USERS", "ALLOWED_USER_IDS"):
        for part in os.environ.get(env_key, "").split(","):
            clean = part.strip()
            if clean:
                ids.add(clean)
    return ids


def is_authorized_user(user_id: str | int | None) -> bool:
    """Return True if user_id is authorized (fails closed when allowlist is configured)."""
    allowed = _allowed_user_ids()
    if not allowed:
        return True
    return str(user_id or "").strip() in allowed


def process_callback_data(
    data: str,
    *,
    user_id: str | int | None,
    ledger: ApprovalLedger,
    chat_id: str | int | None = None,
) -> dict[str, Any]:
    """Pure synchronous callback router returning {ok, toast, edit_text?, reply_markup?, force_reply_for?}."""
    if not is_authorized_user(user_id):
        return {"ok": False, "toast": "⛔ Not authorized.", "alert": True}

    parts = data.split(":", 2)
    if len(parts) < 2:
        return {"ok": False, "toast": "Malformed callback."}
    prefix, action = parts[0], parts[1]
    arg = parts[2] if len(parts) > 2 else ""
    actor = f"tg:{user_id or 'owner'}"
    tg_cfg = get_telegram_control_config()

    if prefix == "appr":
        item = ledger.get(arg)
        if not item:
            return {"ok": False, "toast": "Approval expired or missing.", "alert": True}
        if action in {"allow", "deny"}:
            res = dispatch_approval_resolution(item, action)
            ledger.resolve(arg, action, actor)
            label = "✅ Approved" if action == "allow" else "❌ Denied"
            return {
                "ok": True,
                "toast": label,
                "edit_text": f"<b>{label}</b> by <code>{html.escape(actor)}</code>\n{html.escape(str(item.get('prompt') or '')[:600])}",
                "dispatch": res,
            }
        if action == "reply":
            return {
                "ok": True,
                "toast": "Send your reply as a message.",
                "force_reply_for": arg,
                "force_reply_prompt": f"💬 Reply for [{arg}] ({item.get('source')}):\n{str(item.get('prompt') or '')[:200]}",
            }
        if action == "ai":
            draft = generate_safe_omniroute_reply(item, model=str(tg_cfg.get("idle_auto_reply_model") or "auto/fast"))
            if item.get("destructive"):
                return {
                    "ok": True,
                    "toast": "Safety gate: review AI draft before sending.",
                    "edit_text": (
                        f"<b>🤖 AI Draft (manual confirm required)</b>\n"
                        f"<i>{html.escape(draft)}</i>\n\n"
                        f"Original: {html.escape(str(item.get('prompt') or '')[:400])}"
                    ),
                    "reply_markup": {"inline_keyboard": [[
                        {"text": "✅ Approve & Send", "callback_data": f"appr:allow:{arg}"},
                        {"text": "❌ Deny", "callback_data": f"appr:deny:{arg}"},
                    ]]},
                }
            res = dispatch_approval_resolution(item, "reply", reply_text=draft)
            ledger.resolve(arg, "ai_reply", actor, reply_text=draft)
            return {
                "ok": True,
                "toast": "🤖 AI reply sent.",
                "edit_text": f"<b>🤖 AI Auto-Reply Sent</b>\n<i>{html.escape(draft)}</i>",
                "dispatch": res,
            }
        if action == "switch":
            rot = rotate_account(item.get("node") or None)
            return {"ok": bool(rot.get("ok")), "toast": f"Rotated account ({'ok' if rot.get('ok') else rot.get('error', 'err')})."}

    if prefix == "quota_ctrl":
        if action == "rotate":
            rot = rotate_best_account()
            return {"ok": bool(rot.get("ok")), "toast": f"Rotated ({'ok' if rot.get('ok') else rot.get('error', 'err')})"}
        if action == "relay":
            set_relay_mode(arg)
            snap = collect_quota_overview()
            t, b, kb, _ = render_quota_card(snap)
            return {"ok": True, "toast": f"Relay -> {arg}", "edit_text": f"<b>{t}</b>\n{b}", "reply_markup": {"inline_keyboard": kb}}
        snap = collect_quota_overview()
        t, b, kb, _ = render_quota_card(snap)
        return {"ok": True, "toast": "Quota refreshed.", "edit_text": f"<b>{t}</b>\n{b}", "reply_markup": {"inline_keyboard": kb}}

    if prefix == "agy_ctrl":
        if action == "rotate":
            rotate_account(None if arg in {"", "all"} else arg)
        elif action == "resume":
            resume_session(None if arg in {"", "all"} else arg)
        elif action == "wake" and arg:
            wake_node(arg)
        elif action == "stop" and arg:
            stop_node(arg)
        t, b, kb, _ = render_agy_status_card(all_nodes_status())
        return {"ok": True, "toast": f"AGY {action} done.", "edit_text": f"<b>{t}</b>\n{b}", "reply_markup": {"inline_keyboard": kb}}

    if prefix == "paseo_ctrl":
        if action == "stop" and arg:
            paseo_stop(arg)
        elif action == "status" and arg:
            st = paseo_status(arg)
            return {"ok": True, "toast": "Status loaded.", "edit_text": f"<b>Paseo {html.escape(arg)}</b>\n<pre>{html.escape(str(st)[:800])}</pre>"}
        elif action == "perms":
            perms = paseo_list_pending_permissions()
            return {"ok": True, "toast": "Permissions loaded.", "edit_text": f"<b>Paseo Permissions</b>\n<pre>{html.escape(str(perms)[:800])}</pre>"}
        data_p = paseo_list()
        agents = data_p.get("agents", []) if isinstance(data_p, dict) else (data_p if isinstance(data_p, list) else [])
        t, b, kb, _ = render_paseo_card(agents)
        return {"ok": True, "toast": f"Paseo {action} done.", "edit_text": f"<b>{t}</b>\n{b}", "reply_markup": {"inline_keyboard": kb}}

    if prefix == "fleet_ctrl":
        if action == "wake" and arg:
            wake_node(arg)
        elif action == "stop" and arg:
            stop_node(arg)
        nodes = all_nodes_status()
        snap = collect_quota_overview()
        t, b, kb, _ = render_fleet_card(nodes, len(ledger.list_pending()), snap.get("best_available_pct"))
        return {"ok": True, "toast": "Fleet refreshed.", "edit_text": f"<b>{t}</b>\n{b}", "reply_markup": {"inline_keyboard": kb}}

    return {"ok": False, "toast": f"Unsupported action: {prefix}:{action}"}


def build_platform_handler_factory(ledger: ApprovalLedger):
    """Return a PTB-compatible handler factory for BOTH `telegram` and `aegisbot` platforms."""

    def _factory(native: Any = None, adapter: Any = None) -> list[Any]:
        try:
            from telegram import ForceReply, InlineKeyboardButton, InlineKeyboardMarkup
            from telegram.ext import CallbackQueryHandler, MessageHandler, filters
        except ImportError:
            logger.debug("python-telegram-bot not installed; skipping PTB handler registration.")
            return []

        def _to_markup(raw: dict[str, Any] | None) -> Any:
            if not raw or not raw.get("inline_keyboard"):
                return None
            return InlineKeyboardMarkup([
                [InlineKeyboardButton(**btn) for btn in row] for row in raw["inline_keyboard"]
            ])

        async def _on_callback(update: Any, context: Any) -> None:
            query = getattr(update, "callback_query", None)
            if not query:
                return
            user = getattr(query, "from_user", None)
            chat = getattr(getattr(query, "message", None), "chat", None)
            result = process_callback_data(
                str(query.data or ""),
                user_id=getattr(user, "id", None),
                ledger=ledger,
                chat_id=getattr(chat, "id", None),
            )
            await query.answer(text=result.get("toast", ""), show_alert=bool(result.get("alert")))
            if result.get("force_reply_for") and chat is not None:
                sent = await context.bot.send_message(
                    chat_id=chat.id,
                    text=result["force_reply_prompt"],
                    reply_markup=ForceReply(selective=True),
                )
                _PENDING_FORCE_REPLIES[(str(chat.id), int(sent.message_id))] = str(result["force_reply_for"])
                return
            tg_cfg = get_telegram_control_config()
            if result.get("edit_text") and (tg_cfg.get("card_style") or {}).get("in_place_edit", True):
                await query.edit_message_text(
                    text=result["edit_text"],
                    parse_mode="HTML",
                    reply_markup=_to_markup(result.get("reply_markup")),
                )

        async def _on_force_reply(update: Any, context: Any) -> None:
            msg = getattr(update, "message", None)
            if not msg or not getattr(msg, "reply_to_message", None):
                return
            chat_id = str(getattr(getattr(msg, "chat", None), "id", ""))
            reply_to_id = int(getattr(msg.reply_to_message, "message_id", 0))
            aid = _PENDING_FORCE_REPLIES.pop((chat_id, reply_to_id), None)
            if not aid:
                return
            user = getattr(msg, "from_user", None)
            if not is_authorized_user(getattr(user, "id", None)):
                await msg.reply_text("⛔ Not authorized.")
                return
            item = ledger.get(aid)
            if not item:
                await msg.reply_text("Approval already closed.")
                return
            reply_text = str(getattr(msg, "text", "") or "").strip()
            dispatch_approval_resolution(item, "reply", reply_text=reply_text)
            ledger.resolve(aid, "reply", f"tg:{getattr(user, 'id', 'owner')}", reply_text=reply_text)
            await msg.reply_text(f"✅ Reply sent for [{aid}].")

        handlers = [
            CallbackQueryHandler(_on_callback, pattern=CALLBACK_PATTERN),
            MessageHandler(filters.REPLY & filters.TEXT & (~filters.COMMAND), _on_force_reply),
        ]
        if native is not None and hasattr(native, "add_handler"):
            for handler in handlers:
                try:
                    native.add_handler(handler, group=-1)
                except TypeError:
                    native.add_handler(handler)
        return handlers

    return _factory

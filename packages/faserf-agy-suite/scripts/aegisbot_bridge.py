"""AegisBot Connector API bridge & Bot API 9.x HTML card renderers for Telegram control."""

from __future__ import annotations

import asyncio
import html
import json
import logging
import os
import urllib.error
import urllib.request
from typing import Any

from config_store import get_telegram_control_config, load_config

logger = logging.getLogger("faserf_agy_suite.aegisbot_bridge")


def _safe_cb(data: str) -> str:
    """Guarantee Telegram inline button callback_data fits within 64 UTF-8 bytes."""
    raw = data.encode("utf-8")
    if len(raw) <= 64:
        return data
    return raw[:64].decode("utf-8", errors="ignore")


def resolve_aegisbot_creds() -> tuple[str, str]:
    """Resolve (base_url, connector_token) from env or config.json."""
    cfg_url = str(load_config().get("services", {}).get("aegisbot_url") or "").strip()
    url = (os.environ.get("AEGISBOT_URL", "").strip() or cfg_url).rstrip("/")
    token = (
        os.environ.get("AEGISBOT_CONNECTOR_TOKEN", "").strip()
        or os.environ.get("AEGISBOT_API_KEY", "").strip()
    )
    return url, token


def _post_json(url: str, payload: dict[str, Any], *, token: str = "", timeout: float = 12.0) -> dict[str, Any]:
    headers = {"Accept": "application/json", "Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(
        url,
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            body = json.loads(raw) if raw.strip() else {}
            return {"ok": True, "status_code": resp.status, **(body if isinstance(body, dict) else {"data": body})}
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        return {"ok": False, "status_code": exc.code, "error": raw[:240] or f"HTTP {exc.code}"}
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return {"ok": False, "status_code": 0, "error": str(exc)}


def _emergency_telegram_send(
    text: str,
    *,
    inline_keyboard: list[list[dict[str, Any]]] | None = None,
    parse_mode: str = "HTML",
    chat_id: str | None = None,
    thread_id: int | None = None,
) -> dict[str, Any]:
    """Emergency-only direct api.telegram.org fallback when AegisBot is unreachable."""
    bot_token = os.environ.get("TELEGRAM_BOT_TOKEN", "").strip()
    target_chat = (chat_id or os.environ.get("TELEGRAM_CHAT_ID", "") or os.environ.get("AEGISBOT_HOME_CHANNEL", "")).strip()
    if not bot_token or not target_chat:
        return {"ok": False, "error": "AegisBot unreachable and direct Telegram credentials not configured."}
    payload: dict[str, Any] = {
        "chat_id": target_chat,
        "text": text[:4090],
        "parse_mode": parse_mode,
        "disable_web_page_preview": True,
    }
    if thread_id is not None:
        payload["message_thread_id"] = int(thread_id)
    if inline_keyboard:
        payload["reply_markup"] = {"inline_keyboard": inline_keyboard}
    res = _post_json(f"https://api.telegram.org/bot{bot_token}/sendMessage", payload, timeout=12.0)
    res["transport"] = "telegram_emergency_fallback"
    return res


def send_card(
    title: str,
    body_html: str,
    *,
    inline_keyboard: list[list[dict[str, Any]]] | None = None,
    copy_buttons: list[dict[str, str]] | None = None,
    expandable_details: str = "",
    topic: str = "",
    tag: str = "",
    replace_tag: bool = False,
    endpoint: str = "notify",
    chat_id: str | None = None,
) -> dict[str, Any]:
    """Send a Bot API 9.x HTML interactive card via AegisBot Connector API (emergency TG fallback)."""
    tg_cfg = get_telegram_control_config()
    style = tg_cfg.get("card_style") or {}
    text = f"<b>{html.escape(title)}</b>\n{body_html}" if title else body_html
    if expandable_details and style.get("expandable_details", True):
        text += f"\n\n<blockquote expandable><b>Details</b>\n{html.escape(expandable_details[:1200])}</blockquote>"

    rows: list[list[dict[str, Any]]] = [list(r) for r in (inline_keyboard or []) if r]
    if copy_buttons and style.get("copy_buttons", True):
        crow: list[dict[str, Any]] = []
        for item in copy_buttons[:2]:
            label = str(item.get("text") or "").strip()
            copy_val = str(item.get("copy_text") or "").strip()
            if label and copy_val:
                crow.append({"text": label, "copy_text": {"text": copy_val[:256]}})
        if crow:
            rows.append(crow)

    base_url, token = resolve_aegisbot_creds()
    if base_url and token:
        payload: dict[str, Any] = {
            "title": title,
            "message": body_html,
            "text": text,
            "parse_mode": "HTML",
            "topic": topic or str(tg_cfg.get("topic_code") or "code"),
            "tag": tag,
            "replace_tag": replace_tag,
            "inline_keyboard": rows,
        }
        if chat_id:
            payload["chat_id"] = str(chat_id)
        if expandable_details and style.get("expandable_details", True):
            payload["expandable_details"] = expandable_details[:1200]
        if copy_buttons and style.get("copy_buttons", True):
            payload["copy_buttons"] = copy_buttons[:2]
        res = _post_json(f"{base_url}/api/v1/hermes-connector/{endpoint}", payload, token=token, timeout=12.0)
        if res.get("ok"):
            res["transport"] = "aegisbot"
            return res
        logger.warning("AegisBot connector %s failed (%s); trying emergency Telegram fallback.", endpoint, res.get("error"))

    return _emergency_telegram_send(text, inline_keyboard=rows or None, chat_id=chat_id)


async def asend_card(*args: Any, **kwargs: Any) -> dict[str, Any]:
    return await asyncio.to_thread(send_card, *args, **kwargs)


def render_approval_card(
    approval: dict[str, Any],
    *,
    card_style: dict[str, Any] | None = None,
) -> tuple[str, str, list[list[dict[str, Any]]], str]:
    """Build (title, body_html, inline_keyboard, expandable_details) for an approval record."""
    style = card_style or get_telegram_control_config().get("card_style") or {}
    aid = str(approval.get("approval_id") or "")
    source = str(approval.get("source") or "agent")
    node = str(approval.get("node") or "")
    destructive = bool(approval.get("destructive"))
    badge = "🔴 GATE" if destructive else "🟡 QUESTION"
    title = f"{badge} · {source}" + (f" ({node})" if node else "")
    prompt_esc = html.escape(str(approval.get("prompt") or "")[:900])
    auto_note = (
        "\n<i>Auto-reply disabled (safety gate).</i>"
        if destructive or not approval.get("auto_reply_at")
        else "\n<i>Safe auto-reply armed if unanswered.</i>"
    )
    body = f"{prompt_esc}{auto_note}"

    row1 = [
        {"text": "✅ Approve", "callback_data": _safe_cb(f"appr:allow:{aid}")},
        {"text": "❌ Deny", "callback_data": _safe_cb(f"appr:deny:{aid}")},
        {"text": "💬 Reply", "callback_data": _safe_cb(f"appr:reply:{aid}")},
    ]
    row2: list[dict[str, Any]] = []
    if style.get("show_auto_reply_button", True):
        row2.append({"text": "🤖 Auto-Reply AI", "callback_data": _safe_cb(f"appr:ai:{aid}")})
    if style.get("show_switch_account_button", True) and source.startswith("agy"):
        row2.append({"text": "🔄 Switch Account", "callback_data": _safe_cb(f"appr:switch:{aid}")})
    kb = [row1] + ([row2] if row2 else [])
    details = str(approval.get("details") or "")
    return title, body, kb, details


def render_quota_card(snapshot: dict[str, Any]) -> tuple[str, str, list[list[dict[str, Any]]], str]:
    """Render unified quota card with rotate & relay controls."""
    relay = str(snapshot.get("relay_mode") or "off")
    best = snapshot.get("best_available_pct")
    best_str = f"{best:.1f}%" if isinstance(best, (int, float)) else "n/a"
    lines = [
        f"Best available: <b>{html.escape(best_str)}</b>",
        f"Relay mode: <code>{html.escape(relay)}</code> (auto &lt; {snapshot.get('auto_relay_threshold_pct', 15)}%)",
    ]
    accts = snapshot.get("accounts") or []
    for acct in accts[:6]:
        mark = "🟢" if acct.get("active") else ("⛔" if acct.get("tos_blocked") else "⚪")
        lines.append(f"{mark} <code>{html.escape(str(acct.get('email', '?'))[:28])}</code> — {acct.get('effective_pct', '?')}%")
    kb = [
        [
            {"text": "🔄 Refresh", "callback_data": _safe_cb("quota_ctrl:refresh:all")},
            {"text": "🔀 Rotate Best", "callback_data": _safe_cb("quota_ctrl:rotate:all")},
        ],
        [
            {"text": "Relay: Off", "callback_data": _safe_cb("quota_ctrl:relay:off")},
            {"text": "Omni", "callback_data": _safe_cb("quota_ctrl:relay:omniroute")},
            {"text": "AGX", "callback_data": _safe_cb("quota_ctrl:relay:agx")},
            {"text": "Paseo", "callback_data": _safe_cb("quota_ctrl:relay:paseo")},
        ],
    ]
    details = json.dumps({"nodes": snapshot.get("nodes", []), "omniroute": snapshot.get("omniroute", {})}, ensure_ascii=False)[:1000]
    return "📊 Unified Quota & Relay", "\n".join(lines), kb, details


def render_agy_status_card(nodes_status: list[dict[str, Any]]) -> tuple[str, str, list[list[dict[str, Any]]], str]:
    """Render AGY Headless fleet status card."""
    lines: list[str] = []
    kb: list[list[dict[str, Any]]] = [[{"text": "🔄 Refresh", "callback_data": _safe_cb("agy_ctrl:refresh:all")}, {"text": "🔀 Rotate", "callback_data": _safe_cb("agy_ctrl:rotate:all")}]]
    for st in nodes_status[:6]:
        name = str(st.get("node") or "node")
        ok = bool(st.get("ok"))
        waiting = bool(st.get("waiting_for_user"))
        perms = int(st.get("pending_permissions_count") or 0)
        icon = "🟡" if (waiting or perms) else ("🟢" if ok else "🔴")
        lines.append(f"{icon} <b>{html.escape(name)}</b> — {'waiting' if waiting else ('online' if ok else 'offline')}" + (f" ({perms} perms)" if perms else ""))
        short_n = name[:20]
        kb.append([
            {"text": f"▶ Resume {short_n[:10]}", "callback_data": _safe_cb(f"agy_ctrl:resume:{short_n}")},
            {"text": "⚡ Wake", "callback_data": _safe_cb(f"agy_ctrl:wake:{short_n}")},
            {"text": "💤 Stop", "callback_data": _safe_cb(f"agy_ctrl:stop:{short_n}")},
        ])
    if not lines:
        lines.append("<i>No AGY Headless nodes configured.</i>")
    return "🤖 AGY Headless Fleet", "\n".join(lines), kb, ""


def render_paseo_card(agents: list[dict[str, Any]]) -> tuple[str, str, list[list[dict[str, Any]]], str]:
    """Render active Paseo coding agents card."""
    lines: list[str] = []
    kb: list[list[dict[str, Any]]] = [[
        {"text": "🔄 Refresh", "callback_data": _safe_cb("paseo_ctrl:refresh:all")},
        {"text": "🔐 Permissions", "callback_data": _safe_cb("paseo_ctrl:perms:all")},
    ]]
    for agent in agents[:6]:
        aid = str(agent.get("id") or agent.get("agentId") or "")
        short_id = aid[:12]
        title = str(agent.get("title") or short_id or "agent")[:36]
        state = str(agent.get("status") or "unknown")
        lines.append(f"• <b>{html.escape(title)}</b> [<code>{html.escape(short_id)}</code>] — {html.escape(state)}")
        if short_id:
            kb.append([
                {"text": f"ℹ {short_id[:8]}", "callback_data": _safe_cb(f"paseo_ctrl:status:{short_id}")},
                {"text": "🛑 Stop", "callback_data": _safe_cb(f"paseo_ctrl:stop:{short_id}")},
            ])
    if not lines:
        lines.append("<i>No active Paseo agents.</i>")
    return "💻 Paseo Coding Agents", "\n".join(lines), kb, ""


def render_fleet_card(
    nodes_status: list[dict[str, Any]],
    pending_count: int,
    quota_pct: float | None,
) -> tuple[str, str, list[list[dict[str, Any]]], str]:
    """Render combined Fleet overview card."""
    online = sum(1 for n in nodes_status if n.get("ok"))
    q_str = f"{quota_pct:.1f}%" if isinstance(quota_pct, (int, float)) else "n/a"
    lines = [
        f"Nodes online: <b>{online}/{len(nodes_status)}</b>",
        f"Pending approvals: <b>{pending_count}</b>",
        f"Best quota: <b>{html.escape(q_str)}</b>",
    ]
    kb = [[
        {"text": "🔄 Refresh", "callback_data": _safe_cb("fleet_ctrl:refresh:all")},
        {"text": "📊 Quota", "callback_data": _safe_cb("quota_ctrl:refresh:all")},
        {"text": "🤖 AGY", "callback_data": _safe_cb("agy_ctrl:refresh:all")},
    ]]
    return "🛰 Fleet Overview", "\n".join(lines), kb, ""

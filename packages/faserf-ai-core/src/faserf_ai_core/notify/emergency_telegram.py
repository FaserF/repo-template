"""Minimal direct api.telegram.org emergency fallback when AegisBot is unreachable."""

from __future__ import annotations

import asyncio
import json
import logging
import time
import urllib.request
import uuid
from collections.abc import Awaitable, Callable
from dataclasses import dataclass
from typing import Any

logger = logging.getLogger(__name__)

EmergencyTransport = Callable[[str, dict[str, Any], float], Awaitable[dict[str, Any]]]


@dataclass(frozen=True, slots=True)
class EmergencyTelegramResult:
    """Delivery receipt and reconciliation metadata for emergency Telegram fallback."""

    ok: bool
    message_id: int | None
    chat_id: int | str
    thread_id: int | None
    idempotency_key: str
    sent_at_ts: float
    reconcile_metadata: dict[str, Any]
    error: str | None = None


def _redact_token(text: str, token: str) -> str:
    return text.replace(token, "<redacted-bot-token>") if token else text


def _urllib_post_json(
    url: str, payload: dict[str, Any], timeout_s: float
) -> dict[str, Any]:
    req = urllib.request.Request(  # noqa: S310
        url,
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout_s) as resp:  # noqa: S310
        loaded = json.loads(resp.read().decode("utf-8"))
    return loaded if isinstance(loaded, dict) else {"ok": False}


async def _default_transport(
    url: str, payload: dict[str, Any], timeout_s: float
) -> dict[str, Any]:
    try:
        import aiohttp
    except ImportError:
        return await asyncio.to_thread(_urllib_post_json, url, payload, timeout_s)
    timeout = aiohttp.ClientTimeout(total=timeout_s)
    async with (
        aiohttp.ClientSession(timeout=timeout) as session,
        session.post(url, json=payload) as resp,
    ):
        data = await resp.json(content_type=None)
        return data if isinstance(data, dict) else {"ok": False}


async def send_emergency_telegram_fallback(
    *,
    bot_token: str,
    chat_id: int | str,
    text: str,
    aegisbot_healthy: bool = False,
    thread_id: int | None = None,
    topic: str = "infra",
    parse_mode: str = "HTML",
    disable_notification: bool = False,
    idempotency_key: str | None = None,
    tag: str | None = None,
    replace_tag: str | None = None,
    timeout_s: float = 10.0,
    api_base_url: str = "https://api.telegram.org",
    transport: EmergencyTransport | None = None,
) -> EmergencyTelegramResult:
    """Send direct ``api.telegram.org`` alert ONLY when ``AegisBot`` is unreachable."""
    if aegisbot_healthy:
        raise RuntimeError(
            "send_emergency_telegram_fallback is restricted to AegisBot outage recovery"
        )
    clean_token = bot_token.strip()
    if not clean_token:
        raise ValueError("bot_token must not be empty")
    base = api_base_url.rstrip("/")
    if not base.startswith("https://"):
        raise ValueError("api_base_url must use HTTPS")

    idem_key = (idempotency_key or "").strip() or f"emerg-{uuid.uuid4().hex[:16]}"
    sent_ts = time.time()
    req_payload: dict[str, Any] = {
        "chat_id": chat_id,
        "text": text,
        "parse_mode": parse_mode,
        "disable_notification": bool(disable_notification),
    }
    if thread_id is not None:
        req_payload["message_thread_id"] = int(thread_id)

    try:
        response = await (transport or _default_transport)(
            f"{base}/bot{clean_token}/sendMessage", req_payload, timeout_s
        )
    except Exception as exc:
        safe_err = _redact_token(f"{type(exc).__name__}: {exc}", clean_token)
        logger.warning("Emergency Telegram fallback failed: %s", safe_err)
        return EmergencyTelegramResult(
            ok=False,
            message_id=None,
            chat_id=chat_id,
            thread_id=thread_id,
            idempotency_key=idem_key,
            sent_at_ts=sent_ts,
            reconcile_metadata={
                "emergency_fallback": True,
                "reconcile_silent": False,
                "idempotency_key": idem_key,
                "topic": topic,
            },
            error=safe_err,
        )

    ok = bool(response.get("ok"))
    res_obj = response.get("result")
    msg_id = (
        int(res_obj["message_id"])
        if isinstance(res_obj, dict) and isinstance(res_obj.get("message_id"), int)
        else None
    )
    err_msg = (
        None
        if ok
        else _redact_token(
            str(response.get("description") or "telegram_error"), clean_token
        )
    )
    return EmergencyTelegramResult(
        ok=ok,
        message_id=msg_id,
        chat_id=chat_id,
        thread_id=thread_id,
        idempotency_key=idem_key,
        sent_at_ts=sent_ts,
        reconcile_metadata={
            "emergency_fallback": True,
            "reconcile_silent": ok,
            "telegram_message_id": msg_id,
            "chat_id": chat_id,
            "thread_id": thread_id,
            "idempotency_key": idem_key,
            "topic": topic,
            "tag": tag,
            "replace_tag": replace_tag or tag,
            "sent_at_ts": sent_ts,
        },
        error=err_msg,
    )


__all__ = ["EmergencyTelegramResult", "send_emergency_telegram_fallback"]

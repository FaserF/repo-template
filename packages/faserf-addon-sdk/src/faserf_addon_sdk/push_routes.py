"""Reusable ntfy/UnifiedPush wake publisher, WebPush formatter & push HTTP routes."""

from __future__ import annotations

import asyncio
import inspect
import json
import logging
import urllib.request
import uuid
from collections.abc import Awaitable, Callable, Mapping, Sequence
from typing import Any

logger = logging.getLogger(__name__)
NtfyTransport = Callable[
    [str, dict[str, Any], dict[str, str], float], Awaitable[dict[str, Any]]
]


def format_webpush_payload(
    *,
    title: str,
    message: str,
    notification_id: str | None = None,
    topic: str = "assistant",
    category: str = "general",
    triage_tier: str = "normal",
    silent: bool = False,
    tag: str | None = None,
    replace_tag: str | None = None,
    actions: Sequence[Mapping[str, Any]] | None = None,
    url: str | None = None,
    icon: str | None = None,
    badge: str | None = None,
    media_url: str | None = None,
) -> dict[str, Any]:
    """Format a standardized VAPID WebPush ServiceWorker notification payload."""
    norm_tier = triage_tier.strip().lower()
    norm_tier = norm_tier if norm_tier in {"normal", "digest", "urgent"} else "normal"
    eff_silent = True if norm_tier == "digest" else bool(silent)
    env_id = notification_id or uuid.uuid4().hex
    payload: dict[str, Any] = {
        "title": title.strip(),
        "body": message.strip(),
        "tag": (replace_tag or tag or env_id).strip(),
        "renotify": norm_tier == "urgent" and not eff_silent,
        "silent": eff_silent,
        "requireInteraction": norm_tier == "urgent" and not eff_silent,
        "actions": [
            {
                "action": str(a.get("id") or a.get("action") or "").strip(),
                "title": str(a.get("label") or a.get("title") or "").strip(),
            }
            for a in (actions or ())
            if str(a.get("id") or a.get("action") or "").strip()
        ],
        "data": {
            "id": env_id,
            "topic": topic.strip().lower() or "assistant",
            "category": category.strip().lower() or "general",
            "triage_tier": norm_tier,
            "replace_tag": replace_tag,
            "url": url,
        },
    }
    for key, val in (("icon", icon), ("badge", badge), ("image", media_url)):
        if val:
            payload[key] = val
    return payload


def build_ntfy_wake_payload(
    *,
    ntfy_topic: str,
    message: str = "sync",
    title: str | None = None,
    triage_tier: str = "normal",
    silent: bool = False,
    tag: str | None = None,
    click_url: str | None = None,
    extra: Mapping[str, Any] | None = None,
) -> dict[str, Any]:
    """Build an ntfy / UnifiedPush JSON publish body."""
    clean_topic = ntfy_topic.strip().strip("/")
    if not clean_topic:
        raise ValueError("ntfy_topic must not be empty")
    norm_tier = triage_tier.strip().lower()
    priority = (
        2 if (silent or norm_tier == "digest") else (5 if norm_tier == "urgent" else 3)
    )
    payload: dict[str, Any] = {
        "topic": clean_topic,
        "message": message,
        "priority": priority,
    }
    if title:
        payload["title"] = title
    if tag:
        payload["tags"] = [tag]
    if click_url:
        payload["click"] = click_url
    if extra:
        payload.update(dict(extra))
    return payload


def _urllib_ntfy_post(
    url: str, payload: dict[str, Any], headers: dict[str, str], timeout_s: float
) -> dict[str, Any]:
    req = urllib.request.Request(  # noqa: S310
        url,
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers={"Content-Type": "application/json; charset=utf-8", **headers},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=timeout_s) as resp:  # noqa: S310
        raw = resp.read().decode("utf-8")
    if not raw.strip():
        return {"ok": True}
    loaded = json.loads(raw)
    return loaded if isinstance(loaded, dict) else {"ok": True, "result": loaded}


async def _default_ntfy_transport(
    url: str, payload: dict[str, Any], headers: dict[str, str], timeout_s: float
) -> dict[str, Any]:
    try:
        import aiohttp
    except ImportError:
        return await asyncio.to_thread(
            _urllib_ntfy_post, url, payload, headers, timeout_s
        )
    async with (
        aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=timeout_s)) as s,
        s.post(url, json=payload, headers=headers) as resp,
    ):
        resp.raise_for_status()
        data = await resp.json(content_type=None)
        return data if isinstance(data, dict) else {"ok": True}


class NtfyWakePublisher:
    """Reusable async ntfy / UnifiedPush wake publisher for add-ons and Hub servers."""

    def __init__(
        self,
        base_url: str,
        *,
        default_topic: str = "",
        auth_token: str | None = None,
        timeout_s: float = 8.0,
        transport: NtfyTransport | None = None,
    ) -> None:
        cleaned = base_url.strip().rstrip("/")
        if not cleaned.startswith(("http://", "https://")):
            raise ValueError("base_url must start with http:// or https://")
        self.base_url = cleaned
        self.default_topic = default_topic.strip().strip("/")
        self._auth_token = (auth_token or "").strip() or None
        self.timeout_s = float(timeout_s)
        self._transport = transport or _default_ntfy_transport

    async def publish_wake(
        self,
        *,
        ntfy_topic: str | None = None,
        message: str = "sync",
        title: str | None = None,
        triage_tier: str = "normal",
        silent: bool = False,
        tag: str | None = None,
        click_url: str | None = None,
    ) -> dict[str, Any]:
        topic = (ntfy_topic or self.default_topic).strip().strip("/")
        payload = build_ntfy_wake_payload(
            ntfy_topic=topic,
            message=message,
            title=title,
            triage_tier=triage_tier,
            silent=silent,
            tag=tag,
            click_url=click_url,
        )
        headers = (
            {"Authorization": f"Bearer {self._auth_token}"} if self._auth_token else {}
        )
        try:
            res = await self._transport(self.base_url, payload, headers, self.timeout_s)
            return {"ok": True, **res}
        except Exception as exc:
            safe_err = (
                str(exc).replace(self._auth_token, "<redacted>")
                if self._auth_token
                else str(exc)
            )
            logger.warning("ntfy wake publish failed for topic %s: %s", topic, safe_err)
            return {"ok": False, "error": safe_err}


def make_aiohttp_push_routes(
    *,
    vapid_public_key: str = "",
    ntfy_server_url: str = "",
    on_subscribe: Callable[[dict[str, Any]], Awaitable[None] | None] | None = None,
    on_unsubscribe: Callable[[str], Awaitable[None] | None] | None = None,
    prefix: str = "/api/push",
) -> list[Any]:
    """Build aiohttp routes for WebPush VAPID subscription & UnifiedPush config."""
    from aiohttp import web

    base = prefix.rstrip("/")

    async def _config(_req: web.Request) -> web.Response:
        return web.json_response(
            {
                "vapid_public_key": vapid_public_key,
                "webpush_enabled": bool(vapid_public_key),
                "unified_push_enabled": bool(ntfy_server_url),
                "ntfy_server_url": ntfy_server_url,
            }
        )

    async def _sub(req: web.Request) -> web.Response:
        body = await req.json()
        ep = (
            str(body.get("endpoint") or "").strip() if isinstance(body, Mapping) else ""
        )
        if not ep:
            return web.json_response(
                {"ok": False, "error": "missing_endpoint"}, status=400
            )
        if on_subscribe is not None:
            res = on_subscribe(dict(body))
            if inspect.isawaitable(res):
                await res
        return web.json_response({"ok": True, "endpoint": ep})

    async def _unsub(req: web.Request) -> web.Response:
        body = await req.json()
        ep = (
            str(body.get("endpoint") or "").strip() if isinstance(body, Mapping) else ""
        )
        if not ep:
            return web.json_response(
                {"ok": False, "error": "missing_endpoint"}, status=400
            )
        if on_unsubscribe is not None:
            res = on_unsubscribe(ep)
            if inspect.isawaitable(res):
                await res
        return web.json_response({"ok": True})

    return [
        web.get(f"{base}/config", _config),
        web.post(f"{base}/subscribe", _sub),
        web.post(f"{base}/unsubscribe", _unsub),
    ]


__all__ = [
    "NtfyWakePublisher",
    "build_ntfy_wake_payload",
    "format_webpush_payload",
    "make_aiohttp_push_routes",
]

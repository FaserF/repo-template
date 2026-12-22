"""aiohttp log query & frontend log ingestion routes for faserf-addon-sdk."""

from __future__ import annotations

import logging
import time
from collections import deque
from collections.abc import Awaitable, Callable
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from .logging_utils import RingBufferHandler

DEFAULT_MAX_PAYLOAD_BYTES = 32768
DEFAULT_MAX_MESSAGE_CHARS = 2048
DEFAULT_MAX_STACK_CHARS = 4096
DEFAULT_RATE_LIMIT_EVENTS = 60
DEFAULT_RATE_LIMIT_WINDOW_SEC = 60.0


def make_log_routes(
    logger: logging.Logger,
    buffer: RingBufferHandler,
    *,
    prefix: str = "/api/logs",
    rate_limit_events: int = DEFAULT_RATE_LIMIT_EVENTS,
    rate_limit_window_sec: float = DEFAULT_RATE_LIMIT_WINDOW_SEC,
) -> list[tuple[str, str, Callable[[Any], Awaitable[Any]]]]:
    """Return ``[(method, path, handler), ...]`` for ``GET /api/logs`` & ``POST /api/logs/client``."""
    from aiohttp import web

    from .logging_utils import SecretRedactingFilter

    redactor = SecretRedactingFilter()
    fe_logger = logging.getLogger(f"{logger.name}.frontend")
    hits: dict[str, deque[float]] = {}

    def _allow(key: str) -> bool:
        now = time.monotonic()
        bucket = hits.setdefault(key, deque())
        while bucket and now - bucket[0] > rate_limit_window_sec:
            bucket.popleft()
        if len(bucket) >= rate_limit_events:
            return False
        bucket.append(now)
        return True

    async def _handle_get_logs(request: web.Request) -> web.Response:
        try:
            limit = int(request.query.get("limit", "100"))
        except ValueError:
            limit = 100
        entries = buffer.query(
            level=request.query.get("level"),
            source=request.query.get("source"),
            origin=request.query.get("origin"),
            q=request.query.get("q"),
            limit=limit,
        )
        return web.json_response({"ok": True, "data": {"entries": entries}})

    async def _handle_client_log(request: web.Request) -> web.Response:
        if (request.content_length or 0) > DEFAULT_MAX_PAYLOAD_BYTES:
            return web.json_response(
                {
                    "ok": False,
                    "error": {"code": "too_large", "message": "Payload too large"},
                },
                status=413,
            )
        try:
            payload = await request.json()
        except (ValueError, TypeError, UnicodeDecodeError):
            payload = {}
        events = payload.get("events") if isinstance(payload, dict) else None
        if not isinstance(events, list):
            events = [payload] if isinstance(payload, dict) and payload else []
        client_key = str(request.remote or "anon")
        accepted = 0
        for raw in events[:20]:
            if not isinstance(raw, dict) or not _allow(client_key):
                continue
            from .logging_utils import parse_log_level

            _lvl_name, lvl_int = parse_log_level(raw.get("level"), default="warning")
            msg = redactor.redact(str(raw.get("message", "")))[
                :DEFAULT_MAX_MESSAGE_CHARS
            ]
            if not msg:
                continue
            source = redactor.redact(str(raw.get("source", "ui")))[:120]
            stack = redactor.redact(str(raw.get("stack", "")))[:DEFAULT_MAX_STACK_CHARS]
            trace_id = str(raw.get("trace_id", "") or request.get("trace_id", ""))[:64]
            fe_logger.log(
                lvl_int,
                "[%s] %s",
                source,
                msg,
                extra={
                    "origin": "frontend",
                    "trace_id": trace_id or None,
                    "stack": stack or None,
                },
            )
            accepted += 1
        return web.json_response({"ok": True, "data": {"accepted": accepted}})

    clean = prefix.rstrip("/")
    return [
        ("GET", clean, _handle_get_logs),
        ("POST", f"{clean}/client", _handle_client_log),
    ]

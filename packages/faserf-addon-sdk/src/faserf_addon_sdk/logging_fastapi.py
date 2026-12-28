"""Cusm-grade unified logging extensions for faserf-addon-sdk (FastAPI + WS streaming + DB/anomaly)."""

from __future__ import annotations

import asyncio
import json
import logging
import re
import sys
import threading
import time
import uuid
from collections import deque
from collections.abc import Callable
from datetime import UTC, datetime
from typing import Any

from .logging_utils import (
    DEFAULT_MAX_MESSAGE_CHARS,
    DEFAULT_MAX_PAYLOAD_BYTES,
    DEFAULT_MAX_STACK_CHARS,
    DEFAULT_RATE_LIMIT_EVENTS,
    DEFAULT_RATE_LIMIT_WINDOW_SEC,
    RingBufferHandler,
    SecretRedactingFilter,
    parse_log_level,
)

_QUERY_SECRET_RE = re.compile(
    r"([?&](?:api[_-]?key|apikey|token|auth|access[_-]?token|password|secret|x-emby-token)=)[^&\s'\"]+",
    re.IGNORECASE,
)
_BEARER_RE = re.compile(r"(\bBearer\s+)[A-Za-z0-9._~+/=-]{6,}", re.IGNORECASE)


def redact_access_text(value: str) -> str:
    """Scrub sensitive query parameters and Bearer tokens from HTTP access log strings."""
    cleaned = _QUERY_SECRET_RE.sub(r"\1[REDACTED]", value)
    return _BEARER_RE.sub(r"\1[REDACTED]", cleaned)


class RedactingAccessLogFilter(logging.Filter):
    """Logging filter scrubbing secrets from uvicorn.access and standard log records."""

    def filter(self, record: logging.LogRecord) -> bool:
        if isinstance(record.msg, str):
            record.msg = redact_access_text(record.msg)
        if isinstance(record.args, tuple) and record.args:
            record.args = tuple(
                redact_access_text(a) if isinstance(a, str) else a for a in record.args
            )
        elif isinstance(record.args, dict) and record.args:
            record.args = {
                k: (redact_access_text(v) if isinstance(v, str) else v)
                for k, v in record.args.items()
            }
        return True


class LogBroadcaster:
    """Bounded async fan-out broadcaster for live WS /api/logs/stream subscribers."""

    def __init__(self, *, max_queue_size: int = 200) -> None:
        self._max_queue_size = max(10, int(max_queue_size))
        self._subscribers: set[tuple[asyncio.AbstractEventLoop, asyncio.Queue[dict[str, Any]]]] = set()
        self._lock = threading.Lock()

    def subscribe(self, loop: asyncio.AbstractEventLoop) -> asyncio.Queue[dict[str, Any]]:
        q: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=self._max_queue_size)
        with self._lock:
            self._subscribers.add((loop, q))
        return q

    def unsubscribe(self, q: asyncio.Queue[dict[str, Any]]) -> None:
        with self._lock:
            self._subscribers = {(lp, sq) for lp, sq in self._subscribers if sq is not q}

    def publish(self, entry: dict[str, Any]) -> None:
        with self._lock:
            subs = list(self._subscribers)
        for loop, q in subs:
            if loop.is_closed():
                self.unsubscribe(q)
                continue

            def _push(queue: asyncio.Queue[dict[str, Any]] = q, item: dict[str, Any] = entry) -> None:
                if queue.full():
                    try:
                        queue.get_nowait()
                    except asyncio.QueueEmpty:
                        return
                try:
                    queue.put_nowait(item)
                except asyncio.QueueFull:
                    return

            try:
                loop.call_soon_threadsafe(_push)
            except RuntimeError:
                self.unsubscribe(q)


class WebSocketLogHandler(logging.Handler):
    """Logging handler forwarding redacted log-spec entries to LogBroadcaster."""

    def __init__(
        self,
        broadcaster: LogBroadcaster,
        *,
        redactor: SecretRedactingFilter | None = None,
    ) -> None:
        super().__init__(level=logging.DEBUG)
        self._broadcaster = broadcaster
        self._redactor = redactor or SecretRedactingFilter()

    def emit(self, record: logging.LogRecord) -> None:
        try:
            origin = str(getattr(record, "origin", "backend"))
            entry: dict[str, Any] = {
                "ts": datetime.fromtimestamp(record.created, tz=UTC).isoformat(),
                "level": record.levelname.lower(),
                "origin": origin if origin in ("backend", "frontend") else "backend",
                "source": record.name,
                "component": str(getattr(record, "component", "backend")),
                "message": self._redactor.redact(record.getMessage())[:DEFAULT_MAX_MESSAGE_CHARS],
            }
            trace_id = getattr(record, "trace_id", None)
            if trace_id:
                entry["trace_id"] = str(trace_id)
            if record.exc_info and record.exc_info[0] is not None:
                entry["error_type"] = record.exc_info[0].__name__
                entry["traceback"] = self._redactor.redact(
                    logging.Formatter().formatException(record.exc_info)
                )[:DEFAULT_MAX_STACK_CHARS]
            ctx = getattr(record, "context", None)
            if isinstance(ctx, dict) and ctx:
                entry["context"] = ctx
            self._broadcaster.publish(entry)
        except Exception:
            self.handleError(record)


def install_global_exception_hooks(
    logger: logging.Logger,
    loop: asyncio.AbstractEventLoop | None = None,
) -> None:
    """Install sys, threading, and optional asyncio global exception hooks."""

    def _sys_hook(exc_type: type[BaseException], exc: BaseException, tb: Any) -> None:
        if issubclass(exc_type, KeyboardInterrupt):
            sys.__excepthook__(exc_type, exc, tb)
            return
        logger.critical(
            "Uncaught exception",
            exc_info=(exc_type, exc, tb),
            extra={"origin": "backend", "component": "runtime"},
        )

    def _thread_hook(args: threading.ExceptHookArgs) -> None:
        if args.exc_value is None:
            return
        logger.error(
            "Uncaught thread exception in %s",
            getattr(args.thread, "name", "thread"),
            exc_info=(args.exc_type, args.exc_value, args.exc_traceback),
            extra={"origin": "backend", "component": "thread"},
        )

    sys.excepthook = _sys_hook
    threading.excepthook = _thread_hook
    if loop is not None:
        from .logging_utils import install_asyncio_exception_handler

        install_asyncio_exception_handler(loop, logger)


def log_db_error(
    logger: logging.Logger,
    operation: str,
    exc: BaseException,
    *,
    context: dict[str, Any] | None = None,
) -> None:
    """Log database failures in unified log-spec.json schema."""
    logger.error(
        "Database error during %s: %s",
        operation,
        exc,
        exc_info=(type(exc), exc, exc.__traceback__),
        extra={
            "origin": "backend",
            "component": "database",
            "error_type": type(exc).__name__,
            "context": {"operation": operation, **(context or {})},
        },
    )


def log_anomaly(
    logger: logging.Logger,
    anomaly_type: str,
    message: str,
    *,
    source: str,
    component: str = "integrity",
    context: dict[str, Any] | None = None,
    reporter: Any | None = None,
) -> None:
    """Log runtime/UX anomalies as ERROR and optionally enqueue for coalesced reporting."""
    full_ctx = {"anomaly_type": anomaly_type, **(context or {})}
    logger.error(
        "[anomaly:%s] %s",
        anomaly_type,
        message,
        extra={
            "origin": "backend",
            "component": component,
            "context": full_ctx,
        },
    )
    if reporter is not None and hasattr(reporter, "record_event"):
        reporter.record_event(
            category="anomaly",
            error_type=anomaly_type,
            message=message,
            context={"source": source, **full_ctx},
        )


def create_fastapi_log_middleware(
    logger: logging.Logger,
    *,
    reporter: Any | None = None,
) -> Callable[..., Any]:
    """Return a FastAPI/Starlette HTTP middleware adding X-Trace-Id and capturing 5xx/errors."""

    async def _log_middleware(request: Any, call_next: Callable[[Any], Any]) -> Any:
        trace_id = str(request.headers.get("X-Trace-Id") or request.headers.get("X-Request-ID") or uuid.uuid4().hex[:12])
        request.state.trace_id = trace_id
        try:
            response = await call_next(request)
        except Exception as exc:
            logger.exception(
                "Unhandled FastAPI error %s %s: %s",
                request.method,
                request.url.path,
                exc,
                extra={"origin": "backend", "component": "api", "trace_id": trace_id},
            )
            if reporter is not None and hasattr(reporter, "record_event"):
                reporter.record_event(
                    category="backend",
                    error_type=type(exc).__name__,
                    message=f"{request.method} {request.url.path}: {exc}",
                    context={"trace_id": trace_id},
                )
            raise
        status = int(getattr(response, "status_code", 200))
        if status >= 500:
            logger.error(
                "HTTP %d %s %s",
                status,
                request.method,
                request.url.path,
                extra={"origin": "backend", "component": "api", "trace_id": trace_id},
            )
            if reporter is not None and hasattr(reporter, "record_event"):
                reporter.record_event(
                    category="backend",
                    error_type=f"HTTP{status}",
                    message=f"HTTP {status} on {request.method} {request.url.path}",
                    context={"trace_id": trace_id},
                )
        response.headers["X-Trace-Id"] = trace_id
        return response

    return _log_middleware


def make_fastapi_log_router(
    logger: logging.Logger,
    buffer: RingBufferHandler,
    *,
    broadcaster: LogBroadcaster | None = None,
    auth_dep: Callable[..., Any] | None = None,
    reporter: Any | None = None,
    prefix: str = "/api/logs",
    rate_limit_events: int = DEFAULT_RATE_LIMIT_EVENTS,
    rate_limit_window_sec: float = DEFAULT_RATE_LIMIT_WINDOW_SEC,
) -> Any:
    """Build FastAPI router exposing /api/logs, /client, /download, /export/sentinel, /level, /stream."""
    from fastapi import (
        APIRouter,
        Depends,
        HTTPException,
        Request,
        WebSocket,
        WebSocketDisconnect,
    )
    from fastapi.responses import JSONResponse, Response

    deps = [Depends(auth_dep)] if auth_dep is not None else []
    router = APIRouter(prefix=prefix.rstrip("/"), tags=["logs"])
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

    @router.get("", dependencies=deps)
    async def get_logs(
        level: str | None = None,
        source: str | None = None,
        origin: str | None = None,
        q: str | None = None,
        limit: int = 100,
    ) -> dict[str, Any]:
        entries = buffer.query(level=level, source=source, origin=origin, q=q, limit=limit)
        return {"ok": True, "entries": entries, "data": {"entries": entries}}

    @router.post("/client", dependencies=deps)
    async def ingest_client_logs(request: Request) -> JSONResponse:
        body_bytes = await request.body()
        if len(body_bytes) > DEFAULT_MAX_PAYLOAD_BYTES:
            raise HTTPException(status_code=413, detail="Payload too large")
        try:
            payload = json.loads(body_bytes.decode("utf-8")) if body_bytes else {}
        except (ValueError, UnicodeDecodeError):
            payload = {}
        events = payload.get("events") if isinstance(payload, dict) else None
        if not isinstance(events, list):
            events = [payload] if isinstance(payload, dict) and payload else []
        client_key = request.client.host if request.client else "anon"
        accepted = 0
        for raw in events[:20]:
            if not isinstance(raw, dict) or not _allow(client_key):
                continue
            lvl_name, lvl_int = parse_log_level(raw.get("level"), default="warning")
            msg = redactor.redact(str(raw.get("message") or ""))[:DEFAULT_MAX_MESSAGE_CHARS]
            if not msg:
                continue
            source = redactor.redact(str(raw.get("source") or "ui"))[:120]
            component = redactor.redact(str(raw.get("component") or "frontend"))[:60]
            stack = redactor.redact(str(raw.get("stack") or ""))[:DEFAULT_MAX_STACK_CHARS]
            trace_id = str(raw.get("trace_id") or getattr(request.state, "trace_id", ""))[:64]
            context = raw.get("context") if isinstance(raw.get("context"), dict) else {}
            fe_logger.log(
                lvl_int,
                "[%s] %s",
                source,
                msg,
                extra={
                    "origin": "frontend",
                    "component": component,
                    "trace_id": trace_id or None,
                    "stack": stack or None,
                    "context": context,
                },
            )
            if reporter is not None and lvl_name in ("error", "critical") and hasattr(reporter, "record_event"):
                anomaly = str(context.get("anomaly_type") or "")
                reporter.record_event(
                    category="anomaly" if anomaly else "frontend",
                    error_type=anomaly or str(raw.get("error_type") or lvl_name.upper()),
                    message=msg,
                    stack_trace=stack,
                    context={"source": source, "component": component, **context},
                )
            accepted += 1
        return JSONResponse({"ok": True, "accepted": accepted, "data": {"accepted": accepted}})

    @router.get("/download", dependencies=deps)
    async def download_logs(limit: int = 250) -> Response:
        entries = buffer.query(limit=limit)
        body = "\n".join(json.dumps(e, ensure_ascii=False) for e in entries)
        return Response(
            content=body,
            media_type="application/x-ndjson",
            headers={"Content-Disposition": 'attachment; filename="logs.jsonl"'},
        )

    @router.get("/export/sentinel", dependencies=deps)
    async def export_sentinel_logs(limit: int = 100) -> dict[str, Any]:
        entries = buffer.query(limit=limit)
        errors = [e for e in entries if e.get("level") in ("error", "critical")]
        return {
            "schema": "faserf-sentinel-log-export/v1",
            "generated_at": datetime.now(tz=UTC).isoformat(),
            "level": logging.getLevelName(logger.level).lower(),
            "total_entries": len(entries),
            "error_count": len(errors),
            "entries": entries,
        }

    @router.post("/level", dependencies=deps)
    async def set_log_level(request: Request) -> dict[str, Any]:
        data = await request.json()
        lvl_name, lvl_int = parse_log_level(data.get("level") if isinstance(data, dict) else "info")
        logger.setLevel(lvl_int)
        logging.getLogger().setLevel(lvl_int)
        return {"ok": True, "level": lvl_name}

    @router.websocket("/stream")
    async def stream_logs(websocket: WebSocket) -> None:
        if broadcaster is None:
            await websocket.close(code=1011)
            return
        await websocket.accept()
        q = broadcaster.subscribe(asyncio.get_running_loop())
        try:
            while True:
                entry = await q.get()
                await websocket.send_json(entry)
        except WebSocketDisconnect:
            return
        finally:
            broadcaster.unsubscribe(q)

    return router

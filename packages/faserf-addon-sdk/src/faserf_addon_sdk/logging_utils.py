"""Unified logging, redaction, ring buffer, and aiohttp error hooks for HA add-ons/apps."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import re
import sys
import threading
import time
import uuid
from collections import deque
from collections.abc import Awaitable, Callable, Mapping
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

DEFAULT_OPTIONS_PATH = "/data/options.json"
DEFAULT_BUFFER_SIZE = 250
DEFAULT_MAX_PAYLOAD_BYTES = 32768
DEFAULT_MAX_MESSAGE_CHARS = 4000
DEFAULT_MAX_STACK_CHARS = 8000
DEFAULT_RATE_LIMIT_EVENTS = 30
DEFAULT_RATE_LIMIT_WINDOW_SEC = 60.0
VALID_FORMATS: tuple[str, ...] = ("ha", "json", "text")

_LEVEL_MAP: dict[str, int] = {
    "debug": logging.DEBUG,
    "trace": logging.DEBUG,
    "info": logging.INFO,
    "notice": logging.INFO,
    "warning": logging.WARNING,
    "warn": logging.WARNING,
    "error": logging.ERROR,
    "critical": logging.CRITICAL,
    "fatal": logging.CRITICAL,
}

_FALLBACK_SCRUBBERS: tuple[tuple[re.Pattern[str], str], ...] = (
    (
        re.compile(
            r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"
        ),
        "[REDACTED_PRIVATE_KEY]",
    ),
    (
        re.compile(
            r"((?:Authorization|X-Api-Key|X-Auth-Token|Cookie|Set-Cookie)\s*[:=]\s*(?:(?:Bearer|Basic|Token)\s+)?)([^\s;\"']+)",
            re.IGNORECASE,
        ),
        r"\1[REDACTED_TOKEN]",
    ),
    (
        re.compile(r"(\bBearer\s+)([A-Za-z0-9._~+/=-]{8,})", re.IGNORECASE),
        r"\1[REDACTED_TOKEN]",
    ),
    (
        re.compile(r"\b([a-zA-Z][a-zA-Z0-9+.-]*://)([^:@/\s]+):([^@/\s]+)@"),
        r"\1[REDACTED_CRED]@",
    ),
    (
        re.compile(
            r"((?:password|passwd|pwd|secret|token|api[_-]?key|access_token|refresh_token|client_secret|pin|passphrase|session_id|session_token|cookie)\s*[:=]\s*['\"]?)([^\s'\",;}\]]+)",
            re.IGNORECASE,
        ),
        r"\1[REDACTED_SECRET]",
    ),
    (
        re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"),
        "[REDACTED_EMAIL]",
    ),
)


@dataclass(frozen=True, slots=True)
class AddonLogConfig:
    """Resolved add-on / app logging configuration."""

    level_name: str = "info"
    level: int = logging.INFO
    log_format: str = "ha"
    debug: bool = False


def parse_log_level(raw: Any, default: str = "info") -> tuple[str, int]:
    """Normalize log level string to ``(canonical_name, logging_int)``."""
    candidate = str(raw).strip().lower() if raw is not None else default
    if candidate == "warn":
        candidate = "warning"
    if candidate not in _LEVEL_MAP:
        candidate = default if default in _LEVEL_MAP else "info"
    if candidate in ("trace",):
        return "debug", logging.DEBUG
    if candidate in ("notice",):
        return "info", logging.INFO
    if candidate in ("fatal",):
        return "critical", logging.CRITICAL
    return candidate, _LEVEL_MAP[candidate]


def load_addon_log_config(
    options_path: str | Path = DEFAULT_OPTIONS_PATH,
    *,
    env: Mapping[str, str] | None = None,
    default_level: str = "info",
    default_format: str = "ha",
) -> AddonLogConfig:
    """Load config with precedence: ``/data/options.json`` -> ``LOG_LEVEL`` env -> default."""
    environ = env if env is not None else os.environ
    opts: dict[str, Any] = {}
    path = Path(options_path)
    if path.is_file():
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                opts = loaded
        except (OSError, json.JSONDecodeError):
            opts = {}
    debug_flag = bool(opts.get("debug", False))
    raw_level = opts.get("log_level") or environ.get("LOG_LEVEL") or default_level
    if debug_flag:
        raw_level = "debug"
    level_name, level_int = parse_log_level(raw_level, default=default_level)
    raw_fmt = (
        str(opts.get("log_format") or environ.get("LOG_FORMAT") or default_format)
        .strip()
        .lower()
    )
    log_format = raw_fmt if raw_fmt in VALID_FORMATS else default_format
    return AddonLogConfig(
        level_name=level_name,
        level=level_int,
        log_format=log_format,
        debug=debug_flag or level_int == logging.DEBUG,
    )


def _load_scrubbers(
    rules_path: Path | None = None,
) -> tuple[tuple[re.Pattern[str], str], ...]:
    candidates: list[Path] = []
    if rules_path is not None:
        candidates.append(rules_path)
    candidates.append(
        Path(__file__).resolve().parents[3]
        / "shared"
        / "issue-reporter"
        / "redactor-rules.json"
    )
    for path in candidates:
        if not path.is_file():
            continue
        try:
            payload = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        raw = payload.get("scrubbers")
        if not isinstance(raw, list):
            continue
        compiled: list[tuple[re.Pattern[str], str]] = []
        for item in raw:
            if not isinstance(item, dict):
                continue
            pat, repl = item.get("pattern"), item.get("replacement")
            if not isinstance(pat, str) or not isinstance(repl, str):
                continue
            flags = re.IGNORECASE if item.get("ignore_case") else 0
            py_repl = re.sub(r"\$(\d+)", r"\\\1", repl)
            try:
                compiled.append((re.compile(pat, flags), py_repl))
            except re.error:
                continue
        if compiled:
            return tuple(compiled)
    return _FALLBACK_SCRUBBERS


class SecretRedactingFilter(logging.Filter):
    """Scrubs secrets and PII from log messages and exception text."""

    def __init__(self, rules_path: Path | None = None) -> None:
        super().__init__()
        self._scrubbers = _load_scrubbers(rules_path)

    def redact(self, text: str) -> str:
        result = text
        for pattern, replacement in self._scrubbers:
            result = pattern.sub(replacement, result)
        return result

    def filter(self, record: logging.LogRecord) -> bool:
        try:
            msg = record.getMessage()
        except (TypeError, ValueError):
            msg = str(record.msg)
        record.msg = self.redact(msg)
        record.args = ()
        if record.exc_text:
            record.exc_text = self.redact(record.exc_text)
        return True


class HaLogFormatter(logging.Formatter):
    """Formats logs as clean HA Supervisor lines or single-line JSONL."""

    def __init__(
        self,
        log_format: str = "ha",
        *,
        redactor: SecretRedactingFilter | None = None,
    ) -> None:
        super().__init__()
        self.log_format = log_format if log_format in VALID_FORMATS else "ha"
        self._redactor = redactor or SecretRedactingFilter()

    def format(self, record: logging.LogRecord) -> str:
        ts = datetime.fromtimestamp(record.created, tz=UTC).strftime(
            "%Y-%m-%d %H:%M:%S"
        )
        msg = self._redactor.redact(record.getMessage())
        origin = getattr(record, "origin", "backend")
        trace_id = getattr(record, "trace_id", None)
        if self.log_format == "json":
            payload: dict[str, Any] = {
                "ts": datetime.fromtimestamp(record.created, tz=UTC).isoformat(),
                "level": record.levelname.lower(),
                "origin": origin if origin in ("backend", "frontend") else "backend",
                "source": record.name,
                "message": msg[:DEFAULT_MAX_MESSAGE_CHARS],
            }
            if trace_id:
                payload["trace_id"] = str(trace_id)
            if record.exc_info and record.exc_info[0] is not None:
                payload["error_type"] = record.exc_info[0].__name__
                payload["traceback"] = self._redactor.redact(
                    self.formatException(record.exc_info)
                )[:DEFAULT_MAX_STACK_CHARS]
            return json.dumps(payload, ensure_ascii=False)
        prefix = f"[{ts}] {record.levelname:<8} [{record.name}]"
        if trace_id:
            prefix = f"{prefix} [{trace_id}]"
        line = f"{prefix} {msg}"
        if record.exc_info and record.exc_info[0] is not None:
            tb = self._redactor.redact(self.formatException(record.exc_info))
            return f"{line}\n{tb}"
        return line


class RingBufferHandler(logging.Handler):
    """Bounded in-memory structured ring buffer for LogViewer and AI diagnostics."""

    def __init__(
        self,
        maxlen: int = DEFAULT_BUFFER_SIZE,
        *,
        redactor: SecretRedactingFilter | None = None,
    ) -> None:
        super().__init__(level=logging.DEBUG)
        self._entries: deque[dict[str, Any]] = deque(maxlen=max(10, maxlen))
        self._redactor = redactor or SecretRedactingFilter()

    def emit(self, record: logging.LogRecord) -> None:
        try:
            origin = getattr(record, "origin", "backend")
            entry: dict[str, Any] = {
                "ts": datetime.fromtimestamp(record.created, tz=UTC).isoformat(),
                "level": record.levelname.lower(),
                "origin": origin if origin in ("backend", "frontend") else "backend",
                "source": record.name,
                "message": self._redactor.redact(record.getMessage())[
                    :DEFAULT_MAX_MESSAGE_CHARS
                ],
            }
            if getattr(record, "trace_id", None):
                entry["trace_id"] = str(record.trace_id)
            if record.exc_info and record.exc_info[0] is not None:
                entry["error_type"] = record.exc_info[0].__name__
                entry["traceback"] = self._redactor.redact(
                    logging.Formatter().formatException(record.exc_info)
                )[:DEFAULT_MAX_STACK_CHARS]
            elif getattr(record, "stack", None):
                entry["stack"] = self._redactor.redact(str(record.stack))[
                    :DEFAULT_MAX_STACK_CHARS
                ]
            self._entries.append(entry)
        except Exception:
            self.handleError(record)

    def query(
        self,
        *,
        level: str | None = None,
        source: str | None = None,
        origin: str | None = None,
        q: str | None = None,
        limit: int = 100,
    ) -> list[dict[str, Any]]:
        lvl_l = level.strip().lower() if level and level.lower() != "all" else None
        src_l = source.strip().lower() if source else None
        org_l = origin.strip().lower() if origin and origin.lower() != "all" else None
        q_l = q.strip().lower() if q else None
        out: list[dict[str, Any]] = []
        for item in self._entries:
            if lvl_l and item["level"] != lvl_l:
                continue
            if org_l and item["origin"] != org_l:
                continue
            if src_l and src_l not in item["source"].lower():
                continue
            if q_l and q_l not in f"{item['source']} {item['message']}".lower():
                continue
            out.append(item)
        return out[-max(1, min(limit, len(self._entries) or 1)) :]


def install_asyncio_exception_handler(
    loop: asyncio.AbstractEventLoop,
    logger: logging.Logger,
) -> None:
    """Route unhandled asyncio task exceptions into *logger*."""

    def _handler(_loop: asyncio.AbstractEventLoop, context: dict[str, Any]) -> None:
        exc = context.get("exception")
        msg = context.get("message", "Unhandled asyncio exception")
        if exc is not None:
            logger.error(
                "%s: %s", msg, exc, exc_info=(type(exc), exc, exc.__traceback__)
            )
        else:
            logger.error("%s", msg)

    loop.set_exception_handler(_handler)


def setup_addon_logging(
    app_name: str,
    *,
    options_path: str | Path = DEFAULT_OPTIONS_PATH,
    buffer_size: int = DEFAULT_BUFFER_SIZE,
    install_hooks: bool = True,
    rules_path: Path | None = None,
) -> tuple[logging.Logger, RingBufferHandler, AddonLogConfig]:
    """Configure root + app logger with HA formatter, redaction, ring buffer, & excepthooks."""
    cfg = load_addon_log_config(options_path=options_path)
    redactor = SecretRedactingFilter(rules_path=rules_path)
    formatter = HaLogFormatter(cfg.log_format, redactor=redactor)
    buf = RingBufferHandler(maxlen=buffer_size, redactor=redactor)

    root = logging.getLogger()
    root.setLevel(cfg.level)
    if not any(isinstance(f, SecretRedactingFilter) for f in root.filters):
        root.addFilter(redactor)
    if not any(getattr(h, "_faserf_stream", False) for h in root.handlers):
        stream = logging.StreamHandler(sys.stdout)
        stream.setFormatter(formatter)
        stream.addFilter(redactor)
        stream._faserf_stream = True  # type: ignore[attr-defined]
        root.addHandler(stream)
    if not any(isinstance(h, RingBufferHandler) for h in root.handlers):
        root.addHandler(buf)

    app_logger = logging.getLogger(app_name)
    app_logger.setLevel(cfg.level)

    if install_hooks:

        def _sys_hook(
            exc_type: type[BaseException], exc: BaseException, tb: Any
        ) -> None:
            if issubclass(exc_type, KeyboardInterrupt):
                sys.__excepthook__(exc_type, exc, tb)
                return
            app_logger.critical("Uncaught exception", exc_info=(exc_type, exc, tb))

        def _thread_hook(args: threading.ExceptHookArgs) -> None:
            if args.exc_value is None:
                return
            app_logger.error(
                "Uncaught thread exception in %s",
                getattr(args.thread, "name", "thread"),
                exc_info=(args.exc_type, args.exc_value, args.exc_traceback),
            )

        sys.excepthook = _sys_hook
        threading.excepthook = _thread_hook

    return app_logger, buf, cfg


def create_aiohttp_log_middleware(
    logger: logging.Logger,
) -> Callable[[Any, Callable[[Any], Awaitable[Any]]], Awaitable[Any]]:
    """Create aiohttp middleware attaching ``X-Request-ID`` and logging unhandled errors."""

    async def _middleware(
        request: Any,
        handler: Callable[[Any], Awaitable[Any]],
    ) -> Any:
        trace_id = str(request.headers.get("X-Request-ID") or uuid.uuid4().hex[:12])
        request["trace_id"] = trace_id
        try:
            response = await handler(request)
        except Exception as exc:
            logger.exception(
                "Unhandled HTTP error %s %s: %s",
                request.method,
                request.path,
                exc,
                extra={"trace_id": trace_id},
            )
            raise
        status = int(getattr(response, "status", 200))
        if status >= 500:
            logger.error(
                "HTTP %d %s %s",
                status,
                request.method,
                request.path,
                extra={"trace_id": trace_id},
            )
        response.headers["X-Request-ID"] = trace_id
        return response

    return _middleware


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

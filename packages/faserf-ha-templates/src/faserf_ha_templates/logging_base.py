"""Unified logging, redaction, ring buffer, and frontend-error bridge for HA integrations."""

from __future__ import annotations

import json
import logging
import re
import time
from collections import deque
from dataclasses import dataclass
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

VALID_LEVELS: tuple[str, ...] = ("debug", "info", "warning", "error", "critical")
_LEVEL_MAP: dict[str, int] = {
    "debug": logging.DEBUG,
    "info": logging.INFO,
    "warning": logging.WARNING,
    "warn": logging.WARNING,
    "error": logging.ERROR,
    "critical": logging.CRITICAL,
    "fatal": logging.CRITICAL,
}
DEFAULT_BUFFER_SIZE = 250
DEFAULT_MAX_PAYLOAD_BYTES = 32768
DEFAULT_MAX_MESSAGE_CHARS = 4000
DEFAULT_MAX_STACK_CHARS = 8000
DEFAULT_RATE_LIMIT_EVENTS = 30
DEFAULT_RATE_LIMIT_WINDOW_SEC = 60.0

_FALLBACK_SCRUBBERS: tuple[tuple[str, re.Pattern[str], str], ...] = (
    (
        "private_key",
        re.compile(
            r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"
        ),
        "[REDACTED_PRIVATE_KEY]",
    ),
    (
        "auth_header",
        re.compile(
            r"((?:Authorization|X-Api-Key|X-Auth-Token|Cookie|Set-Cookie)\s*[:=]\s*(?:(?:Bearer|Basic|Token)\s+)?)([^\s;\"']+)",
            re.IGNORECASE,
        ),
        r"\1[REDACTED_TOKEN]",
    ),
    (
        "bearer_inline",
        re.compile(r"(\bBearer\s+)([A-Za-z0-9._~+/=-]{8,})", re.IGNORECASE),
        r"\1[REDACTED_TOKEN]",
    ),
    (
        "url_credentials",
        re.compile(r"\b([a-zA-Z][a-zA-Z0-9+.-]*://)([^:@/\s]+):([^@/\s]+)@"),
        r"\1[REDACTED_CRED]@",
    ),
    (
        "kv_secret",
        re.compile(
            r"((?:password|passwd|pwd|secret|token|api[_-]?key|access_token|refresh_token|client_secret|pin|passphrase|session_id|session_token|cookie)\s*[:=]\s*['\"]?)([^\s'\",;}\]]+)",
            re.IGNORECASE,
        ),
        r"\1[REDACTED_SECRET]",
    ),
    (
        "email",
        re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b"),
        "[REDACTED_EMAIL]",
    ),
    (
        "ipv4",
        re.compile(
            r"\b(?:(?:25[0-5]|2[0-4]\d|1?\d?\d)\.){3}(?:25[0-5]|2[0-4]\d|1?\d?\d)\b"
        ),
        "[REDACTED_IP]",
    ),
)


@dataclass(frozen=True, slots=True)
class LogConfig:
    """Resolved integration logging configuration."""

    level_name: str = "info"
    level: int = logging.INFO
    enable_frontend_log_forwarding: bool = True


def format_exception_detail(exc: BaseException) -> str:
    """Return ``ClassName: message`` when non-empty, else ``ClassName`` (never blank)."""
    msg = str(exc).strip()
    return f"{type(exc).__name__}: {msg}" if msg else type(exc).__name__


def parse_log_level(raw: Any, default: str = "info") -> tuple[str, int]:
    """Normalize a log level string to ``(name, logging_int)``."""
    candidate = str(raw).strip().lower() if raw is not None else default
    if candidate == "warn":
        candidate = "warning"
    if candidate not in _LEVEL_MAP:
        candidate = default if default in _LEVEL_MAP else "info"
    return candidate, _LEVEL_MAP[candidate]


def load_log_config(entry: Any | None, *, default_level: str = "info") -> LogConfig:
    """Load log configuration from ``entry.options`` -> ``entry.data`` -> default."""
    options = getattr(entry, "options", None) or {}
    data = getattr(entry, "data", None) or {}
    raw_level = options.get("log_level", data.get("log_level", default_level))
    level_name, level_int = parse_log_level(raw_level, default=default_level)
    raw_fwd = options.get(
        "enable_frontend_log_forwarding",
        data.get("enable_frontend_log_forwarding", True),
    )
    return LogConfig(
        level_name=level_name,
        level=level_int,
        enable_frontend_log_forwarding=bool(raw_fwd),
    )


def _load_scrubbers(
    rules_path: Path | None = None,
) -> tuple[tuple[str, re.Pattern[str], str], ...]:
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
        raw_scrubbers = payload.get("scrubbers")
        if not isinstance(raw_scrubbers, list):
            continue
        compiled: list[tuple[str, re.Pattern[str], str]] = []
        for item in raw_scrubbers:
            if not isinstance(item, dict):
                continue
            pat = item.get("pattern")
            repl = item.get("replacement")
            name = str(item.get("name", "rule"))
            if not isinstance(pat, str) or not isinstance(repl, str):
                continue
            flags = re.IGNORECASE if item.get("ignore_case") else 0
            py_repl = re.sub(r"\$(\d+)", r"\\\1", repl)
            try:
                compiled.append((name, re.compile(pat, flags), py_repl))
            except re.error:
                continue
        if compiled:
            return tuple(compiled)
    return _FALLBACK_SCRUBBERS


class SecretRedactingFilter(logging.Filter):
    """Logging filter that scrubs secrets, tokens, emails, and private hosts."""

    def __init__(self, rules_path: Path | None = None) -> None:
        super().__init__()
        self._scrubbers = _load_scrubbers(rules_path)

    def redact(self, text: str) -> str:
        """Apply all compiled redaction patterns to *text*."""
        result = text
        for _name, pattern, replacement in self._scrubbers:
            result = pattern.sub(replacement, result)
        return result

    def filter(self, record: logging.LogRecord) -> bool:
        try:
            rendered = record.getMessage()
        except (TypeError, ValueError):
            rendered = str(record.msg)
        record.msg = self.redact(rendered)
        record.args = ()
        if record.exc_text:
            record.exc_text = self.redact(record.exc_text)
        return True


class StructuredRingBufferHandler(logging.Handler):
    """In-memory bounded ring buffer storing structured redacted log entries."""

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
            message = self._redactor.redact(record.getMessage())
            origin = getattr(record, "origin", "backend")
            entry: dict[str, Any] = {
                "ts": datetime.fromtimestamp(record.created, tz=UTC).isoformat(),
                "level": record.levelname.lower(),
                "origin": origin if origin in ("backend", "frontend") else "backend",
                "source": record.name,
                "message": message[:DEFAULT_MAX_MESSAGE_CHARS],
            }
            trace_id = getattr(record, "trace_id", None)
            if trace_id:
                entry["trace_id"] = str(trace_id)
            component = getattr(record, "component", None)
            if component:
                entry["component"] = str(component)
            if record.exc_info and record.exc_info[0] is not None:
                entry["error_type"] = record.exc_info[0].__name__
                formatter = logging.Formatter()
                entry["traceback"] = self._redactor.redact(
                    formatter.formatException(record.exc_info)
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
        """Return matching entries (newest last), capped at *limit*."""
        level_l = level.strip().lower() if level and level.lower() != "all" else None
        source_l = source.strip().lower() if source else None
        origin_l = (
            origin.strip().lower() if origin and origin.lower() != "all" else None
        )
        q_l = q.strip().lower() if q else None
        matched: list[dict[str, Any]] = []
        for item in self._entries:
            if level_l and item["level"] != level_l:
                continue
            if origin_l and item["origin"] != origin_l:
                continue
            if source_l and source_l not in item["source"].lower():
                continue
            if q_l and q_l not in f"{item['source']} {item['message']}".lower():
                continue
            matched.append(item)
        return matched[-max(1, min(limit, len(self._entries) or 1)) :]


class _SlidingWindowRateLimiter:
    def __init__(self, max_events: int, window_sec: float) -> None:
        self._max_events = max_events
        self._window_sec = window_sec
        self._hits: dict[str, deque[float]] = {}

    def allow(self, key: str) -> bool:
        now = time.monotonic()
        bucket = self._hits.setdefault(key, deque())
        while bucket and now - bucket[0] > self._window_sec:
            bucket.popleft()
        if len(bucket) >= self._max_events:
            return False
        bucket.append(now)
        return True


def setup_integration_logging(
    domain: str,
    entry: Any | None = None,
    *,
    logger: logging.Logger | None = None,
    buffer_size: int = DEFAULT_BUFFER_SIZE,
    rules_path: Path | None = None,
) -> tuple[logging.Logger, StructuredRingBufferHandler, SecretRedactingFilter]:
    """Idempotently configure redaction + structured ring buffer on an integration logger."""
    target = logger or logging.getLogger(f"custom_components.{domain}")
    redactor = next(
        (f for f in target.filters if isinstance(f, SecretRedactingFilter)),
        None,
    )
    if redactor is None:
        redactor = SecretRedactingFilter(rules_path=rules_path)
        target.addFilter(redactor)
    buf = next(
        (h for h in target.handlers if isinstance(h, StructuredRingBufferHandler)),
        None,
    )
    if buf is None:
        buf = StructuredRingBufferHandler(maxlen=buffer_size, redactor=redactor)
        target.addHandler(buf)
    if entry is not None:
        apply_log_level_from_entry(target, entry)
    return target, buf, redactor


def apply_log_level_from_entry(
    logger: logging.Logger,
    entry: Any | None,
    *,
    default_level: str = "info",
) -> LogConfig:
    """Apply ``log_level`` from ``entry.options`` / ``entry.data`` to *logger*."""
    cfg = load_log_config(entry, default_level=default_level)
    logger.setLevel(cfg.level)
    return cfg


def register_frontend_log_endpoint(
    hass: Any,
    domain: str,
    *,
    buffer: StructuredRingBufferHandler | None = None,
    redactor: SecretRedactingFilter | None = None,
    max_events: int = DEFAULT_RATE_LIMIT_EVENTS,
    window_sec: float = DEFAULT_RATE_LIMIT_WINDOW_SEC,
) -> None:
    """Register ``POST /api/{domain}/logs/client`` and ``GET /api/{domain}/logs`` on HA HTTP."""
    from aiohttp import web
    from homeassistant.components.http import HomeAssistantView

    from .panel_api_base import json_error, json_ok, read_json_body, require_ha_admin

    fe_logger = logging.getLogger(f"custom_components.{domain}.frontend")
    scrub = redactor or SecretRedactingFilter()
    limiter = _SlidingWindowRateLimiter(max_events, window_sec)

    class _ClientLogView(HomeAssistantView):  # type: ignore[misc]
        url = f"/api/{domain}/logs/client"
        name = f"api:{domain}:logs:client"
        requires_auth = True

        async def post(self, request: web.Request) -> web.Response:
            content_len = request.content_length or 0
            if content_len > DEFAULT_MAX_PAYLOAD_BYTES:
                return json_error("Payload too large", status=413, code="too_large")
            user = request.get("hass_user")
            client_key = str(getattr(user, "id", None) or request.remote or "anon")
            payload = await read_json_body(request)
            events = payload.get("events")
            if not isinstance(events, list):
                events = [payload] if payload else []
            accepted = 0
            for raw in events[:20]:
                if not isinstance(raw, dict) or not limiter.allow(client_key):
                    continue
                lvl_name, lvl_int = parse_log_level(raw.get("level"), default="warning")
                msg = scrub.redact(str(raw.get("message", "")))[
                    :DEFAULT_MAX_MESSAGE_CHARS
                ]
                if not msg:
                    continue
                source = scrub.redact(str(raw.get("source", "ui")))[:120]
                stack = scrub.redact(str(raw.get("stack", "")))[
                    :DEFAULT_MAX_STACK_CHARS
                ]
                trace_id = str(raw.get("trace_id", ""))[:64]
                extra = {
                    "origin": "frontend",
                    "component": source,
                    "trace_id": trace_id or None,
                    "stack": stack or None,
                }
                suffix = (
                    f" | stack={stack}" if stack and lvl_int >= logging.ERROR else ""
                )
                fe_logger.log(
                    lvl_int,
                    "[%s] %s%s",
                    source,
                    msg,
                    suffix,
                    extra=extra,
                )
                accepted += 1
                _ = lvl_name
            return json_ok({"accepted": accepted})

    class _ReadLogsView(HomeAssistantView):  # type: ignore[misc]
        url = f"/api/{domain}/logs"
        name = f"api:{domain}:logs:read"
        requires_auth = True

        async def get(self, request: web.Request) -> web.Response:
            denied = require_ha_admin(request)
            if denied is not None:
                return denied
            if buffer is None:
                return json_ok({"entries": []})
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
            return json_ok({"entries": entries})

    hass.http.register_view(_ClientLogView())
    hass.http.register_view(_ReadLogsView())

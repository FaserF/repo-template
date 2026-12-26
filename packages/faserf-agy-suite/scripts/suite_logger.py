"""Unified zero-dependency logging matching FaserF/repo-template shared/logging/log-spec.json."""

from __future__ import annotations

import json
import logging
import os
import sys
import threading
import time
import traceback as tb_mod
from collections import deque
from collections.abc import Callable
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

try:
    import fcntl
except ImportError:  # pragma: no cover - non-POSIX fallback
    fcntl = None  # type: ignore[assignment]

from config_store import load_config, suite_data_dir

_VENDOR_DIR = Path(__file__).resolve().parent / "vendor_shared"
if str(_VENDOR_DIR) not in sys.path:
    sys.path.insert(0, str(_VENDOR_DIR))

from reporter import GitHubIssueReporter, IssueReporterConfig  # noqa: E402

_LEVEL_ORDER: dict[str, int] = {
    "debug": 10,
    "info": 20,
    "warning": 30,
    "error": 40,
    "critical": 50,
    "silent": 100,
}

_SPEC_PATH = _VENDOR_DIR / "log-spec.json"
_SPEC: dict[str, Any] = (
    json.loads(_SPEC_PATH.read_text(encoding="utf-8")) if _SPEC_PATH.is_file() else {}
)
_DEFAULTS = _SPEC.get("defaults") or {}
RING_BUFFER_SIZE = max(1000, int(_DEFAULTS.get("ring_buffer_size", 250)))
MAX_DIAGNOSTICS_ENTRIES = int(_DEFAULTS.get("max_diagnostics_entries", 100))
MAX_MESSAGE_CHARS = int(_DEFAULTS.get("max_message_chars", 4000))
MAX_STACK_CHARS = int(_DEFAULTS.get("max_stack_chars", 8000))
MAX_CLIENT_PAYLOAD_BYTES = int(_DEFAULTS.get("max_client_payload_bytes", 32768))
RATE_LIMIT_EVENTS = int(_DEFAULTS.get("rate_limit_events", 30))
RATE_LIMIT_WINDOW_SEC = float(_DEFAULTS.get("rate_limit_window_sec", 60))
_STALE_TMP_AGE_S = 300.0
_TMP_PRUNED = False


def _load_plugin_version() -> str:
    manifest = Path(__file__).resolve().parent.parent / "plugin.json"
    try:
        data = json.loads(manifest.read_text(encoding="utf-8"))
        ver = str(data.get("version") or "").strip()
        if ver:
            return ver
    except (OSError, json.JSONDecodeError) as exc:
        logging.getLogger("faserf_agy_suite").debug("Unable to read plugin.json version: %s", exc)
    return "1.7.0"


PLUGIN_VERSION = _load_plugin_version()

_LOCK = threading.Lock()
_BUFFER: deque[dict[str, Any]] = deque(maxlen=RING_BUFFER_SIZE)
_CLIENT_TIMESTAMPS: deque[float] = deque()
_REDACTOR = GitHubIssueReporter(IssueReporterConfig(specs_dir=_VENDOR_DIR))
_ERROR_CALLBACKS: list[Callable[[dict[str, Any]], None]] = []
_HOOKS_INSTALLED = False


def logs_path() -> Path:
    """Return path to persistent rotated JSONL log file."""
    return suite_data_dir() / "logs.jsonl"


def redact(text: str) -> str:
    """Redact credentials, tokens, private domains, IPs, emails, and user paths."""
    return _REDACTOR.redact_text(text or "")


def register_error_callback(cb: Callable[[dict[str, Any]], None]) -> None:
    """Register a callback invoked for error/critical events (e.g. opt-in issue reporter)."""
    with _LOCK:
        if cb not in _ERROR_CALLBACKS:
            _ERROR_CALLBACKS.append(cb)


def _effective_level() -> int:
    env_lvl = os.environ.get("AGY_LOG_LEVEL") or os.environ.get("LOG_LEVEL") or ""
    if env_lvl.strip():
        return _LEVEL_ORDER.get(env_lvl.strip().lower(), 20)
    try:
        cfg_lvl = str(load_config(include_env=False).get("modules", {}).get("logging", {}).get("level") or "info")
    except Exception:
        cfg_lvl = "info"
    return _LEVEL_ORDER.get(cfg_lvl.lower(), 20)


def _redact_value(value: Any, max_str: int = 400) -> Any:
    if isinstance(value, str):
        return redact(value)[:max_str]
    if isinstance(value, dict):
        return {str(k)[:64]: _redact_value(v, max_str) for k, v in list(value.items())[:24]}
    if isinstance(value, list):
        return [_redact_value(v, max_str) for v in value[:20]]
    if isinstance(value, (int, float, bool)) or value is None:
        return value
    return redact(str(value))[:max_str]


def _prune_stale_tmp_files(log_file: Path) -> None:
    global _TMP_PRUNED
    if _TMP_PRUNED:
        return
    _TMP_PRUNED = True
    cutoff = time.time() - _STALE_TMP_AGE_S
    for stale in log_file.parent.glob(f"{log_file.name}.*.tmp"):
        try:
            if stale.stat().st_mtime < cutoff:
                stale.unlink(missing_ok=True)
        except OSError:
            continue


def _trim_preserving_priority(lines: list[str], max_items: int) -> list[str]:
    if len(lines) <= max_items:
        return lines
    keep_hi: list[tuple[int, str]] = []
    keep_lo: list[tuple[int, str]] = []
    for idx, ln in enumerate(lines):
        try:
            lvl = str(json.loads(ln).get("level") or "info").lower()
        except json.JSONDecodeError:
            lvl = "info"
        (keep_hi if lvl in ("warning", "error", "critical") else keep_lo).append((idx, ln))
    need_lo = max(0, max_items - len(keep_hi))
    selected = keep_hi[-max_items:] + (keep_lo[-need_lo:] if need_lo else [])
    selected.sort(key=lambda item: item[0])
    return [ln for _, ln in selected]


def _persist_record(record: dict[str, Any]) -> None:
    tmp: Path | None = None
    try:
        p = logs_path()
        p.parent.mkdir(parents=True, exist_ok=True)
        _prune_stale_tmp_files(p)
        lock_p = p.with_suffix(".jsonl.lock")
        tmp = p.parent / f"{p.name}.{os.getpid()}.{threading.get_ident()}.tmp"
        with open(lock_p, "a+", encoding="utf-8") as lfh:
            if fcntl is not None:
                fcntl.flock(lfh.fileno(), fcntl.LOCK_EX)
            try:
                existing: list[str] = []
                if p.is_file():
                    existing = [
                        ln for ln in p.read_text(encoding="utf-8", errors="replace").splitlines() if ln.strip()
                    ]
                existing.append(json.dumps(record, ensure_ascii=False))
                trimmed = _trim_preserving_priority(existing, RING_BUFFER_SIZE)
                tmp.write_text("\n".join(trimmed) + "\n", encoding="utf-8")
                tmp.replace(p)
                tmp = None
            finally:
                if fcntl is not None:
                    fcntl.flock(lfh.fileno(), fcntl.LOCK_UN)
    except OSError as exc:
        sys.stderr.write(f"[suite_logger] failed persisting log record: {exc}\n")
    finally:
        if tmp is not None:
            try:
                tmp.unlink(missing_ok=True)
            except OSError as exc:
                logging.getLogger("faserf_agy_suite").debug("Failed removing temp log %s: %s", tmp, exc)


def _load_persisted_records() -> list[dict[str, Any]]:
    p = logs_path()
    if not p.is_file():
        return []
    out: list[dict[str, Any]] = []
    try:
        for line in p.read_text(encoding="utf-8", errors="replace").splitlines():
            line = line.strip()
            if not line:
                continue
            try:
                obj = json.loads(line)
                if isinstance(obj, dict):
                    out.append(obj)
            except json.JSONDecodeError:
                continue
    except OSError as exc:
        sys.stderr.write(f"[suite_logger] failed reading logs.jsonl: {exc}\n")
    return out


def log_event(
    level: str,
    source: str,
    message: str,
    *,
    origin: str = "backend",
    error: BaseException | None = None,
    error_type: str = "",
    stack: str = "",
    trace_id: str = "",
    component: str = "faserf-agy-suite",
    version: str = "",
    context: dict[str, Any] | None = None,
    emit_stderr: bool = True,
) -> dict[str, Any]:
    """Record a redacted structured log entry matching shared/logging/log-spec.json."""
    lvl = level.strip().lower()
    if lvl == "warn":
        lvl = "warning"
    if lvl not in _LEVEL_ORDER:
        lvl = "info"

    orig = "frontend" if origin == "frontend" else "backend"
    err_t = error_type or (type(error).__name__ if error is not None else "")
    tb_str = stack
    if not tb_str and error is not None:
        tb_str = "".join(tb_mod.format_exception(type(error), error, error.__traceback__))

    clean_msg = redact(str(message))[:MAX_MESSAGE_CHARS]
    record: dict[str, Any] = {
        "ts": datetime.now(UTC).isoformat().replace("+00:00", "Z"),
        "level": lvl,
        "origin": orig,
        "source": str(source)[:80],
        "message": clean_msg,
        "component": component,
        "version": version or PLUGIN_VERSION,
    }
    if err_t:
        record["error_type"] = err_t[:120]
    if tb_str:
        key = "stack" if orig == "frontend" else "traceback"
        record[key] = redact(tb_str)[:MAX_STACK_CHARS]
    if trace_id:
        record["trace_id"] = str(trace_id)[:64]
    if context:
        safe_ctx = _redact_value(context)
        if isinstance(safe_ctx, dict):
            record["context"] = safe_ctx

    with _LOCK:
        _BUFFER.append(record)
        callbacks = list(_ERROR_CALLBACKS) if lvl in ("error", "critical") else []

    if _LEVEL_ORDER[lvl] >= _effective_level() or lvl in ("warning", "error", "critical"):
        _persist_record(record)
        if emit_stderr and lvl in ("error", "critical"):
            sys.stderr.write(f"[{lvl.upper()}] {source}: {clean_msg}\n")

    for cb in callbacks:
        try:
            cb(record)
        except Exception as exc:
            sys.stderr.write(f"[suite_logger] error callback failed: {exc}\n")

    return record


def ingest_frontend_events(events: list[dict[str, Any]]) -> dict[str, Any]:
    """Rate-limited, payload-capped FE -> BE log bridge."""
    raw_size = len(json.dumps(events, default=str, ensure_ascii=False).encode("utf-8"))
    if raw_size > MAX_CLIENT_PAYLOAD_BYTES:
        return {"ok": False, "error": f"Payload exceeds {MAX_CLIENT_PAYLOAD_BYTES} byte limit.", "accepted": 0}
    now = time.monotonic()
    accepted = 0
    dropped_rate = 0
    for ev in events[:20]:
        if not isinstance(ev, dict):
            continue
        with _LOCK:
            cutoff = now - RATE_LIMIT_WINDOW_SEC
            while _CLIENT_TIMESTAMPS and _CLIENT_TIMESTAMPS[0] < cutoff:
                _CLIENT_TIMESTAMPS.popleft()
            if len(_CLIENT_TIMESTAMPS) >= RATE_LIMIT_EVENTS:
                dropped_rate += 1
                continue
            _CLIENT_TIMESTAMPS.append(now)
        log_event(
            str(ev.get("level") or "warning"),
            str(ev.get("source") or "suite-ui"),
            str(ev.get("message") or ""),
            origin="frontend",
            error_type=str(ev.get("error_type") or ""),
            stack=str(ev.get("stack") or ""),
            trace_id=str(ev.get("trace_id") or ""),
            context=ev.get("context") if isinstance(ev.get("context"), dict) else None,
            emit_stderr=False,
        )
        accepted += 1
    return {"ok": True, "accepted": accepted, "dropped_rate_limit": dropped_rate}


def get_recent_logs(*, limit: int = MAX_DIAGNOSTICS_ENTRIES, origin: str = "", level: str = "") -> list[dict[str, Any]]:
    """Return merged persisted + in-memory structured logs filtered by origin/level."""
    records = _load_persisted_records()
    if not records:
        with _LOCK:
            records = list(_BUFFER)
    if origin in ("backend", "frontend"):
        records = [r for r in records if r.get("origin") == origin]
    if level in _LEVEL_ORDER:
        min_ord = _LEVEL_ORDER[level]
        records = [r for r in records if _LEVEL_ORDER.get(str(r.get("level") or "info"), 20) >= min_ord]
    return records[-max(1, min(limit, RING_BUFFER_SIZE)) :]


def export_logs_jsonl(*, limit: int = MAX_DIAGNOSTICS_ENTRIES) -> str:
    """Export recent redacted logs as JSONL text."""
    return "\n".join(json.dumps(r, ensure_ascii=False) for r in get_recent_logs(limit=limit))


def clear_logs() -> dict[str, Any]:
    """Clear in-memory ring buffer and persisted logs.jsonl."""
    with _LOCK:
        _BUFFER.clear()
    p = logs_path()
    if p.is_file():
        p.unlink()
    return {"ok": True, "cleared": True}


def get_logging_stats() -> dict[str, Any]:
    """Return compact logging diagnostics summary for doctor/UI."""
    recs = get_recent_logs(limit=RING_BUFFER_SIZE)
    errors = sum(1 for r in recs if r.get("level") in ("error", "critical"))
    warnings = sum(1 for r in recs if r.get("level") == "warning")
    return {
        "ok": True,
        "count": len(recs),
        "warnings": warnings,
        "errors": errors,
        "ring_buffer_size": RING_BUFFER_SIZE,
        "file": str(logs_path()),
    }


def install_global_excepthooks(source: str = "suite") -> None:
    """Install sys.excepthook and threading.excepthook once per process."""
    global _HOOKS_INSTALLED
    if _HOOKS_INSTALLED:
        return
    _HOOKS_INSTALLED = True

    orig_sys = sys.excepthook
    orig_thr = threading.excepthook

    def _sys_hook(exc_type: type[BaseException], exc: BaseException, exc_tb: Any) -> None:
        if issubclass(exc_type, (KeyboardInterrupt, BrokenPipeError)):
            orig_sys(exc_type, exc, exc_tb)
            return
        log_event("critical", source, str(exc) or exc_type.__name__, error=exc)
        orig_sys(exc_type, exc, exc_tb)

    def _thr_hook(args: threading.ExceptHookArgs) -> None:
        if args.exc_value is not None:
            log_event("error", f"{source}.thread", str(args.exc_value), error=args.exc_value)
        orig_thr(args)

    sys.excepthook = _sys_hook
    threading.excepthook = _thr_hook
    logging.getLogger("faserf_agy_suite").setLevel(_effective_level())

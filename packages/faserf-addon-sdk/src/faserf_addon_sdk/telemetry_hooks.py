"""Structured JSONL telemetry emitter aligned with shared/logging/log-spec.json."""

from __future__ import annotations

import json
import threading
from collections.abc import Mapping
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from .logging_utils import (
    DEFAULT_MAX_MESSAGE_CHARS,
    SecretRedactingFilter,
    parse_log_level,
)


def _redact_value(value: Any, redactor: SecretRedactingFilter) -> Any:
    if isinstance(value, str):
        return redactor.redact(value)[:DEFAULT_MAX_MESSAGE_CHARS]
    if isinstance(value, Mapping):
        return {str(k): _redact_value(v, redactor) for k, v in value.items()}
    if isinstance(value, list):
        return [_redact_value(item, redactor) for item in value]
    return value


class JsonlTelemetryEmitter:
    """Thread-safe JSONL event/anomaly emitter with automatic secret redaction."""

    def __init__(
        self,
        component: str,
        *,
        version: str = "0.0.0",
        output_path: str | Path | None = None,
        min_level: str = "info",
        rules_path: Path | None = None,
    ) -> None:
        self.component = component
        self.version = version
        self.output_path = Path(output_path) if output_path is not None else None
        self._min_level_name, self._min_level = parse_log_level(min_level)
        self._redactor = SecretRedactingFilter(rules_path=rules_path)
        self._lock = threading.Lock()
        self._events: list[dict[str, Any]] = []

    def build_record(
        self,
        level: str,
        source: str,
        message: str,
        *,
        origin: str = "backend",
        trace_id: str | None = None,
        error_type: str | None = None,
        context: Mapping[str, Any] | None = None,
    ) -> dict[str, Any]:
        """Build a redacted log-spec.json compatible telemetry record."""
        canon_level, _ = parse_log_level(level)
        record: dict[str, Any] = {
            "ts": datetime.now(tz=UTC).isoformat(),
            "level": canon_level,
            "origin": origin if origin in ("backend", "frontend") else "backend",
            "source": source,
            "component": self.component,
            "version": self.version,
            "message": self._redactor.redact(str(message))[:DEFAULT_MAX_MESSAGE_CHARS],
        }
        if trace_id:
            record["trace_id"] = str(trace_id)
        if error_type:
            record["error_type"] = str(error_type)
        if context:
            record["context"] = _redact_value(dict(context), self._redactor)
        return record

    def emit(
        self,
        level: str,
        source: str,
        message: str,
        *,
        origin: str = "backend",
        trace_id: str | None = None,
        error_type: str | None = None,
        context: Mapping[str, Any] | None = None,
    ) -> dict[str, Any] | None:
        """Emit a structured telemetry record if it meets min_level."""
        _, numeric = parse_log_level(level)
        if numeric < self._min_level:
            return None
        record = self.build_record(
            level,
            source,
            message,
            origin=origin,
            trace_id=trace_id,
            error_type=error_type,
            context=context,
        )
        with self._lock:
            self._events.append(record)
            if self.output_path is not None:
                self.output_path.parent.mkdir(parents=True, exist_ok=True)
                with self.output_path.open("a", encoding="utf-8") as fh:
                    fh.write(json.dumps(record, ensure_ascii=False) + "\n")
        return record

    def recent(self, limit: int = 100) -> list[dict[str, Any]]:
        """Return up to ``limit`` most recent in-memory events."""
        with self._lock:
            return list(self._events[-max(0, limit) :])


__all__ = ["JsonlTelemetryEmitter"]

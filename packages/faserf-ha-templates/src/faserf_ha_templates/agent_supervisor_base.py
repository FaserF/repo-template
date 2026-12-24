"""Shared autonomous agent supervision, safety, and retry primitives."""

from __future__ import annotations

import re
from dataclasses import dataclass, field

DESTRUCTIVE_ACTION_RE = re.compile(
    r"(?:"
    r"\brm\s+(?:-[a-z]*r[a-z]*f|-[a-z]*f[a-z]*r)\b"
    r"|\bmkfs(?:\.\w+)?\b"
    r"|\bdd\s+if="
    r"|\bgit\s+reset\s+--hard\b"
    r"|\bgit\s+push\b[^\n]*(?:--force(?:-with-lease)?|\s-f\b)"
    r"|\bdrop\s+(?:table|database)\b"
    r"|\b(?:shutdown|reboot)\b"
    r"|\biptables\b"
    r"|\bufw\s+disable\b"
    r"|-----BEGIN\s+[A-Z0-9 ]*PRIVATE\s+KEY-----"
    r"|\b(?:cat|curl|wget|scp|nc|base64|print|echo|dump|upload|exfil\w*)\b"
    r"[^\n]*(?:\.env\b|id_ed25519|id_rsa|private[\s_-]+key)"
    r")",
    re.IGNORECASE,
)

TRANSIENT_ERROR_RE = re.compile(
    r"(?:"
    r"\b(?:429|502|503|504)\b"
    r"|time(?:d)?\s*out|timeout"
    r"|econnreset"
    r"|socket\s+hang\s+up"
    r"|connection\s+refused"
    r"|resource[_\s]pressure"
    r"|overloaded"
    r"|temporarily\s+unavailable"
    r"|network\s+error"
    r"|rate\s+limit(?:ed|ing)?"
    r")",
    re.IGNORECASE,
)

CONTEXT_OVERFLOW_RE = re.compile(
    r"(?:"
    r"context\s+(?:window|length|limit)(?:\s+exceeded)?"
    r"|token\s+limit"
    r"|payload\s+too\s+large"
    r"|\b413\b"
    r"|max(?:imum)?\s+tokens"
    r"|prompt\s+is\s+too\s+long"
    r")",
    re.IGNORECASE,
)


def is_destructive_text(text: str) -> bool:
    """Return True if text describes a destructive command or secret exfiltration."""
    return bool(text and DESTRUCTIVE_ACTION_RE.search(text))


def is_transient_error(text: str) -> bool:
    """Return True if error text matches a transient/retryable upstream failure."""
    return bool(text and TRANSIENT_ERROR_RE.search(text))


def is_context_overflow(text: str) -> bool:
    """Return True if error text indicates a context window or token limit overflow."""
    return bool(text and CONTEXT_OVERFLOW_RE.search(text))


def should_auto_compact(context_pct: float | None, threshold_pct: float = 75.0) -> bool:
    """Return True when context utilization meets or exceeds the compaction threshold."""
    if context_pct is None:
        return False
    return float(context_pct) >= float(threshold_pct)


def should_auto_reply_idle(
    last_user_ts: float | None,
    now_ts: float,
    idle_minutes: float = 30.0,
) -> bool:
    """Return True when the user has been idle for at least idle_minutes."""
    if last_user_ts is None:
        return False
    return (now_ts - last_user_ts) >= (idle_minutes * 60.0)


@dataclass(slots=True)
class RetryTracker:
    """Tracks per-key retry counts and exponential backoff windows."""

    _attempts: dict[str, int] = field(default_factory=dict)
    _last_attempt_ts: dict[str, float] = field(default_factory=dict)

    def attempts(self, key: str) -> int:
        """Return the recorded attempt count for key."""
        return self._attempts.get(key, 0)

    def can_retry(
        self,
        key: str,
        now_ts: float,
        max_retries: int = 3,
        base_backoff: float = 60.0,
    ) -> bool:
        """Return True if key is under max_retries and past its exponential backoff."""
        count = self._attempts.get(key, 0)
        if count >= max_retries:
            return False
        if count == 0:
            return True
        last_ts = self._last_attempt_ts.get(key, 0.0)
        wait_seconds = base_backoff * (2 ** (count - 1))
        return (now_ts - last_ts) >= wait_seconds

    def record_attempt(self, key: str, now_ts: float) -> int:
        """Increment retry counter and update timestamp, returning the new count."""
        count = self._attempts.get(key, 0) + 1
        self._attempts[key] = count
        self._last_attempt_ts[key] = now_ts
        return count

    def clear(self, key: str) -> None:
        """Remove all retry state for key."""
        self._attempts.pop(key, None)
        self._last_attempt_ts.pop(key, None)


__all__ = [
    "CONTEXT_OVERFLOW_RE",
    "DESTRUCTIVE_ACTION_RE",
    "TRANSIENT_ERROR_RE",
    "RetryTracker",
    "is_context_overflow",
    "is_destructive_text",
    "is_transient_error",
    "should_auto_compact",
    "should_auto_reply_idle",
]

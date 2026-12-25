"""Internal transport helpers: headers, retry backoff, payload negotiation, circuit breaker."""

from __future__ import annotations

import hashlib
import json
import random
import time
from collections.abc import Callable, Mapping, Sequence
from email.utils import parsedate_to_datetime
from typing import Any

from .models import (
    CASCADE_MODELS,
    HEADER_CACHE_STRATEGY,
    HEADER_FAILOVER_ZERO_DELAY,
    HEADER_SESSION_SOURCE,
    AICascadeRole,
    OmniRouteConfig,
)


def resolve_models(
    role: AICascadeRole | str,
    explicit_models: Sequence[str] | None = None,
) -> tuple[str, ...]:
    """Return deduplicated ordered candidate models for a cascade role."""
    if explicit_models:
        return tuple(dict.fromkeys(m.strip() for m in explicit_models if m and m.strip()))
    resolved_role = role if isinstance(role, AICascadeRole) else AICascadeRole(role.lower())
    return CASCADE_MODELS[resolved_role]


def build_headers(config: OmniRouteConfig) -> dict[str, str]:
    """Build standard OmniRoute headers including session, cache, and failover metadata."""
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json",
        "User-Agent": config.user_agent,
        HEADER_SESSION_SOURCE: config.session_source,
        HEADER_CACHE_STRATEGY: config.cache_strategy,
    }
    if config.failover_zero_delay:
        headers[HEADER_FAILOVER_ZERO_DELAY] = "1"
    if config.api_key:
        headers["Authorization"] = f"Bearer {config.api_key}"
    return headers


def build_payload(
    model: str,
    messages: Sequence[Mapping[str, Any]],
    *,
    temperature: float | None = None,
    max_tokens: int | None = None,
    use_max_completion_tokens: bool = False,
    response_format: Mapping[str, Any] | None = None,
    extra: Mapping[str, Any] | None = None,
) -> dict[str, Any]:
    payload: dict[str, Any] = {"model": model, "messages": list(messages)}
    if temperature is not None:
        payload["temperature"] = temperature
    if max_tokens is not None:
        key = "max_completion_tokens" if use_max_completion_tokens else "max_tokens"
        payload[key] = max_tokens
    if response_format is not None:
        payload["response_format"] = dict(response_format)
    if extra:
        payload.update(extra)
    return payload


def negotiate_payload_on_400(
    payload: dict[str, Any],
    error_body: str,
    config: OmniRouteConfig,
) -> dict[str, Any] | None:
    """Return adjusted payload when upstream rejects ``max_tokens`` or ``temperature``."""
    low = error_body.lower()
    updated = dict(payload)
    changed = False
    if (
        config.negotiate_max_completion_tokens
        and "max_tokens" in updated
        and "max_completion_tokens" in low
    ):
        updated["max_completion_tokens"] = updated.pop("max_tokens")
        changed = True
    if (
        config.drop_temperature_on_reasoning_reject
        and "temperature" in updated
        and ("temperature" in low or "unsupported" in low)
    ):
        updated.pop("temperature", None)
        changed = True
    return updated if changed else None


def parse_retry_after_seconds(value: str | None) -> float | None:
    """Parse numeric or HTTP-date ``Retry-After`` header into seconds."""
    if not value:
        return None
    stripped = value.strip()
    try:
        return max(0.0, float(stripped))
    except ValueError:
        try:
            dt = parsedate_to_datetime(stripped)
            return max(0.0, dt.timestamp() - time.time())
        except (TypeError, ValueError):
            return None


def compute_backoff_seconds(
    attempt: int,
    config: OmniRouteConfig,
    *,
    retry_after_header: str | None = None,
    rng: Callable[[], float] = random.random,
) -> float:
    """Compute Retry-After-aware exponential backoff with symmetric jitter."""
    parsed = parse_retry_after_seconds(retry_after_header)
    if parsed is not None:
        return min(parsed, config.max_backoff_ms / 1000.0)
    raw_ms = min(config.max_backoff_ms, config.base_backoff_ms * (2**attempt))
    jitter_factor = 1.0 + ((rng() * 2.0) - 1.0) * config.jitter_ratio
    return max(0.0, (raw_ms * jitter_factor) / 1000.0)


def build_cache_key(
    role: str,
    models: Sequence[str],
    messages: Sequence[Mapping[str, Any]],
    *,
    temperature: float | None,
    max_tokens: int | None,
    response_format: Mapping[str, Any] | None,
) -> str:
    canonical = json.dumps(
        {
            "role": role,
            "models": list(models),
            "messages": list(messages),
            "temperature": temperature,
            "max_tokens": max_tokens,
            "response_format": response_format,
        },
        sort_keys=True,
        ensure_ascii=False,
    )
    return f"omniroute:{hashlib.sha256(canonical.encode('utf-8')).hexdigest()}"


class CircuitBreaker:
    """Per-model failure counter opening for ``cooldown_seconds`` after ``threshold`` hits."""

    def __init__(
        self,
        *,
        failure_threshold: int = 5,
        cooldown_seconds: float = 1800.0,
        monotonic: Callable[[], float] | None = None,
    ) -> None:
        self._threshold = max(1, failure_threshold)
        self._cooldown = max(0.0, cooldown_seconds)
        self._monotonic = monotonic or time.monotonic
        self._failures: dict[str, int] = {}
        self._open_until: dict[str, float] = {}

    def is_open(self, model: str) -> bool:
        until = self._open_until.get(model)
        if until is None:
            return False
        if self._monotonic() >= until:
            self._open_until.pop(model, None)
            self._failures.pop(model, None)
            return False
        return True

    def record_success(self, model: str) -> None:
        self._failures.pop(model, None)
        self._open_until.pop(model, None)

    def record_failure(self, model: str) -> bool:
        """Record a failure and return ``True`` if the circuit just opened."""
        count = self._failures.get(model, 0) + 1
        self._failures[model] = count
        if count >= self._threshold:
            self._open_until[model] = self._monotonic() + self._cooldown
            return True
        return False

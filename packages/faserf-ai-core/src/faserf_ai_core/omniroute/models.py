"""Canonical OmniRoute models, cascade roles, and adaptive refresh dataclasses.

Values match ``shared/ai-spec/omniroute-spec.json`` (schemaVersion 1.0.0).
"""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import StrEnum
from typing import Any

DEFAULT_BASE_URL = "http://omniroute:20128/v1"
DEFAULT_USER_AGENT = "faserf-ai-core/11.1.0 (+https://github.com/FaserF/repo-template)"


class AICascadeRole(StrEnum):
    """Canonical OmniRoute model cascade roles."""

    FAST = "fast"
    SMART = "smart"
    REASONING = "reasoning"
    CODING = "coding"
    SECURITY = "security"
    VISION = "vision"
    EMBED = "embed"


CASCADE_MODELS: dict[AICascadeRole, tuple[str, ...]] = {
    AICascadeRole.FAST: ("auto/fast", "auto/system1-router"),
    AICascadeRole.SMART: ("auto/smart", "chat-cascade", "auto/fast"),
    AICascadeRole.REASONING: ("auto/reasoning", "auto/smart", "chat-cascade"),
    AICascadeRole.CODING: ("auto/coding", "auto/smart", "auto/fast"),
    AICascadeRole.SECURITY: ("auto/smart", "auto/coding", "auto/fast"),
    AICascadeRole.VISION: ("auto/vision", "auto/smart"),
    AICascadeRole.EMBED: ("auto/embed", "text-embedding-3-small"),
}

RETRY_STATUS_CODES: frozenset[int] = frozenset({429, 502, 503, 504})

HEADER_SESSION_SOURCE = "X-Session-Source"
HEADER_CACHE_STRATEGY = "X-Cache-Strategy"
HEADER_FAILOVER_ZERO_DELAY = "X-Failover-Zero-Delay"


class OmniRouteError(RuntimeError):
    """Raised when an OmniRoute request fails across all candidate models."""

    def __init__(
        self,
        message: str,
        *,
        status: int | None = None,
        models_tried: tuple[str, ...] = (),
    ) -> None:
        self.status = status
        self.models_tried = models_tried
        suffix = f" (models tried: {', '.join(models_tried)})" if models_tried else ""
        super().__init__(f"{message}{suffix}")


class CircuitOpenError(OmniRouteError):
    """Raised when every candidate model is currently blocked by the circuit breaker."""


@dataclass(slots=True)
class OmniRouteConfig:
    """Client configuration aligned with ``omniroute-spec.json`` resilience settings."""

    base_url: str = DEFAULT_BASE_URL
    api_key: str = ""
    session_source: str = "faserf-ai-core"
    cache_strategy: str = "semantic-ttl"
    connect_timeout_ms: int = 8_000
    read_timeout_ms: int = 45_000
    retry_status_codes: frozenset[int] = field(default_factory=lambda: RETRY_STATUS_CODES)
    max_retries_per_model: int = 2
    base_backoff_ms: int = 400
    max_backoff_ms: int = 8_000
    jitter_ratio: float = 0.25
    circuit_breaker_failure_threshold: int = 5
    circuit_breaker_cooldown_seconds: float = 1800.0
    negotiate_max_completion_tokens: bool = True
    drop_temperature_on_reasoning_reject: bool = True
    failover_zero_delay: bool = True
    default_ttl_seconds: float = 86_400.0
    user_agent: str = DEFAULT_USER_AGENT


@dataclass(slots=True)
class ChatResponse:
    """Normalized OmniRoute chat completion result."""

    content: str
    model: str
    raw: dict[str, Any] = field(default_factory=dict)
    from_cache: bool = False
    usage: dict[str, Any] = field(default_factory=dict)
    attempts: int = 1
    role: str = ""


class AdaptiveActivityTier(StrEnum):
    """User activity decay tier from ``adaptiveRefreshPolicy``."""

    EXCLUDED = "excluded"
    ACTIVE = "active"
    MODERATE = "moderate"
    LOW = "low"
    DORMANT = "dormant"


class AdaptiveRefreshDecisionKind(StrEnum):
    """Refresh decision outcome from ``adaptiveRefreshPolicy``."""

    REFRESH = "refresh"
    SKIP_EXCLUDED_ACCOUNT = "skip_excluded_account"
    SKIP_UNUSED_FEATURE = "skip_unused_feature"
    SKIP_DORMANT_PAUSED = "skip_dormant_paused"
    SKIP_DECAY_COOLDOWN = "skip_decay_cooldown"
    SKIP_UNCHANGED_DELTA = "skip_unchanged_delta"


@dataclass(frozen=True, slots=True)
class AdaptiveRefreshInput:
    """Inputs evaluated by :class:`ActivityAdaptiveRefreshGate`."""

    username: str = ""
    is_hidden: bool = False
    is_disabled: bool = False
    last_activity_days_ago: float | None = None
    last_feature_access_days_ago: float | None = None
    has_cache: bool = False
    cache_age_hours: float | None = None
    watched_items_delta: int = 0
    dismissals_delta: int = 0
    profile_hash_changed: bool = False


@dataclass(frozen=True, slots=True)
class AdaptiveRefreshDecision:
    """Result returned by :class:`ActivityAdaptiveRefreshGate.evaluate`."""

    decision: AdaptiveRefreshDecisionKind
    tier: AdaptiveActivityTier
    reason: str

    @property
    def should_refresh(self) -> bool:
        return self.decision is AdaptiveRefreshDecisionKind.REFRESH

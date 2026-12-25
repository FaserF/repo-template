"""OmniRoute transport, resilience, parsing, caching, and adaptive refresh primitives."""

from __future__ import annotations

from .cache import ActivityAdaptiveRefreshGate, TTLLRUCache
from .client import AsyncOmniRouteClient, SyncOmniRouteClient
from .models import (
    CASCADE_MODELS,
    AdaptiveActivityTier,
    AdaptiveRefreshDecision,
    AdaptiveRefreshDecisionKind,
    AdaptiveRefreshInput,
    AICascadeRole,
    ChatResponse,
    CircuitOpenError,
    OmniRouteConfig,
    OmniRouteError,
)
from .parser import (
    extract_balanced_json,
    extract_choice_content,
    parse_llm_json,
    strip_code_fences,
    strip_think_tags,
)

__all__ = [
    "CASCADE_MODELS",
    "AICascadeRole",
    "ActivityAdaptiveRefreshGate",
    "AdaptiveActivityTier",
    "AdaptiveRefreshDecision",
    "AdaptiveRefreshDecisionKind",
    "AdaptiveRefreshInput",
    "AsyncOmniRouteClient",
    "ChatResponse",
    "CircuitOpenError",
    "OmniRouteConfig",
    "OmniRouteError",
    "SyncOmniRouteClient",
    "TTLLRUCache",
    "extract_balanced_json",
    "extract_choice_content",
    "parse_llm_json",
    "strip_code_fences",
    "strip_think_tags",
]

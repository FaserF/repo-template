"""Unified chat protocol DTOs, RBAC action registry, and offline intent router."""

from __future__ import annotations

from .action_registry import ActionRegistry, ActionSpec, RoleLevel
from .local_router import LocalIntentRouter, RouteMatch
from .protocol import (
    ChatActionDTO,
    ChatMessageDTO,
    ChatSseEvent,
    ChatThreadDTO,
    SendThreadMessageRequest,
    ThreadActionRequest,
    ThreadActionResponse,
)

__all__ = [
    "ActionRegistry",
    "ActionSpec",
    "ChatActionDTO",
    "ChatMessageDTO",
    "ChatSseEvent",
    "ChatThreadDTO",
    "LocalIntentRouter",
    "RoleLevel",
    "RouteMatch",
    "SendThreadMessageRequest",
    "ThreadActionRequest",
    "ThreadActionResponse",
]

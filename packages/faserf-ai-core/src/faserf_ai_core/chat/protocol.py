"""Canonical DTOs & SSE events for `/api/v1/chats/threads` across Hub, Android & UI."""

from __future__ import annotations

import json
from collections.abc import Mapping
from dataclasses import asdict, dataclass, field
from typing import Any, Literal

SseEventType = Literal["draft", "message", "action_sync", "pin_update"]


@dataclass(slots=True)
class ChatActionDTO:
    """Inline action button attached to a chat message."""

    action_id: str
    label: str
    destructive: bool = False
    copy_text: str | None = None
    confirm_token: str | None = None
    resolved_by: str | None = None
    resolved_status: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> ChatActionDTO:
        return cls(
            action_id=str(data.get("action_id", "")),
            label=str(data.get("label", "")),
            destructive=bool(data.get("destructive", False)),
            copy_text=data.get("copy_text"),
            confirm_token=data.get("confirm_token"),
            resolved_by=data.get("resolved_by"),
            resolved_status=data.get("resolved_status"),
        )


@dataclass(slots=True)
class ChatThreadDTO:
    """Canonical representation of a chat/topic thread."""

    id: str
    title: str
    badge: str = ""
    specialist: str = "assistant-general"
    unread_count: int = 0
    last_message: str = ""
    updated_at_ms: int = 0
    role_level: int = 10
    pinned_card: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> ChatThreadDTO:
        return cls(
            id=str(data.get("id", "")),
            title=str(data.get("title", "")),
            badge=str(data.get("badge", "")),
            specialist=str(data.get("specialist", "assistant-general")),
            unread_count=int(data.get("unread_count", 0)),
            last_message=str(data.get("last_message", "")),
            updated_at_ms=int(data.get("updated_at_ms", 0)),
            role_level=int(data.get("role_level", 10)),
            pinned_card=data.get("pinned_card"),
        )


@dataclass(slots=True)
class ChatMessageDTO:
    """Canonical message payload with expandable details, actions, and coalescing."""

    id: str
    thread_id: str
    role: str
    content: str
    author: str | None = None
    created_at_ms: int = 0
    expandable_details: str | None = None
    actions: list[ChatActionDTO] = field(default_factory=list)
    resolved_by: str | None = None
    occurrence_count: int = 1
    queued_offline: bool = False

    def to_dict(self) -> dict[str, Any]:
        payload = asdict(self)
        payload["actions"] = [a.to_dict() for a in self.actions]
        return payload

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> ChatMessageDTO:
        raw_actions = data.get("actions") or []
        return cls(
            id=str(data.get("id", "")),
            thread_id=str(data.get("thread_id", "")),
            role=str(data.get("role", "assistant")),
            content=str(data.get("content", "")),
            author=data.get("author"),
            created_at_ms=int(data.get("created_at_ms", 0)),
            expandable_details=data.get("expandable_details"),
            actions=[ChatActionDTO.from_dict(a) for a in raw_actions],
            resolved_by=data.get("resolved_by"),
            occurrence_count=int(data.get("occurrence_count", 1)),
            queued_offline=bool(data.get("queued_offline", False)),
        )


@dataclass(slots=True)
class SendThreadMessageRequest:
    """Request payload for posting a user message to a thread."""

    thread_id: str
    message: str
    surface: str = "hub"
    reply_to_id: str | None = None

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> SendThreadMessageRequest:
        return cls(
            thread_id=str(data.get("thread_id", "")),
            message=str(data.get("message", "")),
            surface=str(data.get("surface", "hub")),
            reply_to_id=data.get("reply_to_id"),
        )


@dataclass(slots=True)
class ThreadActionRequest:
    """Request payload for executing an inline action on `/api/v1/chats/threads/{id}/actions`."""

    thread_id: str
    action_id: str
    message_id: str | None = None
    confirm_token: str | None = None
    params: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> ThreadActionRequest:
        return cls(
            thread_id=str(data.get("thread_id", "")),
            action_id=str(data.get("action_id", "")),
            message_id=data.get("message_id"),
            confirm_token=data.get("confirm_token"),
            params=dict(data.get("params") or {}),
        )


@dataclass(slots=True)
class ThreadActionResponse:
    """Response payload for an executed or challenged inline action."""

    ok: bool
    status: str
    message: str = ""
    resolved_by: str | None = None
    confirm_token: str | None = None
    requires_confirm: bool = False
    data: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> ThreadActionResponse:
        return cls(
            ok=bool(data.get("ok", False)),
            status=str(data.get("status", "unknown")),
            message=str(data.get("message", "")),
            resolved_by=data.get("resolved_by"),
            confirm_token=data.get("confirm_token"),
            requires_confirm=bool(data.get("requires_confirm", False)),
            data=dict(data.get("data") or {}),
        )


@dataclass(slots=True)
class ChatSseEvent:
    """Server-Sent Event envelope for live thread updates."""

    event: SseEventType
    thread_id: str
    data: dict[str, Any] = field(default_factory=dict)
    event_id: str | None = None

    def to_sse(self) -> str:
        """Serialize as standard SSE wire frame."""
        lines: list[str] = []
        if self.event_id:
            lines.append(f"id: {self.event_id}")
        payload = {"thread_id": self.thread_id, **self.data}
        lines.append(f"event: {self.event}")
        lines.append(f"data: {json.dumps(payload, ensure_ascii=False)}")
        return "\n".join(lines) + "\n\n"


__all__ = [
    "ChatActionDTO",
    "ChatMessageDTO",
    "ChatSseEvent",
    "ChatThreadDTO",
    "SendThreadMessageRequest",
    "SseEventType",
    "ThreadActionRequest",
    "ThreadActionResponse",
]

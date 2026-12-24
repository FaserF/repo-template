"""Canonical multi-surface notification envelope, speech stripper & serializers."""

from __future__ import annotations

import html
import re
import uuid
from collections.abc import Mapping
from dataclasses import dataclass, field
from typing import Any

from ..telegram.bot_api9 import CopyButtonSpec
from ..telegram.html_renderer import enforce_du_form
from ..topics import TOPIC_SLUGS
from .serializers import (
    serialize_for_companion,
    serialize_for_launcher,
    serialize_for_ntfy,
    serialize_for_telegram,
    serialize_for_webpush,
)

TRIAGE_TIERS: tuple[str, ...] = ("normal", "digest", "urgent")
_HTML_TAG_RE = re.compile(r"<[^>]+>")
_FENCED_RE = re.compile(r"```[\s\S]*?```")
_INLINE_CODE_RE = re.compile(r"`([^`\n]+)`")
_MD_LINK_RE = re.compile(r"\[([^\]]+)\]\((https?://[^)\s]+)\)")
_RAW_URL_RE = re.compile(r"https?://\S+")
_MD_FMT_RE = re.compile(r"(\*\*|__|[*_#]+)")
_WS_RE = re.compile(r"\s+")


@dataclass(frozen=True, slots=True)
class NotifyActionSpec:
    """Cross-surface interactive action button specification."""

    id: str
    label: str
    callback_data: str | None = None
    url: str | None = None
    web_app_url: str | None = None
    destructive: bool = False

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "label": self.label,
            "callback_data": self.callback_data,
            "url": self.url,
            "web_app_url": self.web_app_url,
            "destructive": self.destructive,
        }


@dataclass(frozen=True, slots=True)
class ChecklistItemSpec:
    """Checklist task item for Telegram Bot API 9.x and Launcher HUD cards."""

    id: str
    text: str
    checked: bool = False
    parse_mode: str | None = "HTML"

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "text": self.text,
            "checked": self.checked,
            "parse_mode": self.parse_mode,
        }


@dataclass(frozen=True, slots=True)
class LiveCardSpec:
    """Metadata governing in-place Live-Card rendering and progress updates."""

    scope: str
    badge: str = ""
    is_intermediate: bool = False
    metrics: tuple[tuple[str, str], ...] = ()
    footer_html: str | None = None


@dataclass(frozen=True, slots=True)
class NotificationEnvelope:
    """Canonical multi-surface notification envelope matching wire JSON schema."""

    message: str
    id: str = field(default_factory=lambda: uuid.uuid4().hex)
    idempotency_key: str | None = None
    topic: str = "assistant"
    category: str = "general"
    triage_tier: str = "normal"
    silent: bool = False
    live_card_scope: str | None = None
    live_card: LiveCardSpec | None = None
    draft_stream_id: str | None = None
    checklist_items: tuple[ChecklistItemSpec, ...] = ()
    title: str | None = None
    parse_mode: str = "HTML"
    tag: str | None = None
    replace_tag: str | None = None
    occurrence_count: int = 1
    expandable_details: str | None = None
    actions: tuple[NotifyActionSpec, ...] = ()
    copy_buttons: tuple[CopyButtonSpec, ...] = ()
    media_url: str | None = None
    show_caption_above_media: bool = False
    effect: str | None = None
    tts_policy: str = "never"
    target_surfaces: tuple[str, ...] = ()
    escalate_after_s: int | None = None
    fallback_policy: str = "companion_and_ntfy"

    def normalized_topic(self) -> str:
        slug = self.topic.strip().lower()
        return slug if slug in TOPIC_SLUGS else "assistant"

    def normalized_tier(self) -> str:
        tier = self.triage_tier.strip().lower()
        return tier if tier in TRIAGE_TIERS else "normal"

    def to_dict(self) -> dict[str, Any]:
        scope = self.live_card_scope or (
            self.live_card.scope if self.live_card else None
        )
        return {
            "id": self.id,
            "idempotency_key": self.idempotency_key,
            "topic": self.normalized_topic(),
            "category": self.category,
            "triage_tier": self.normalized_tier(),
            "silent": self.silent,
            "live_card_scope": scope,
            "draft_stream_id": self.draft_stream_id,
            "checklist_items": [i.to_dict() for i in self.checklist_items],
            "title": self.title,
            "message": self.message,
            "parse_mode": self.parse_mode,
            "tag": self.tag,
            "replace_tag": self.replace_tag,
            "occurrence_count": max(1, self.occurrence_count),
            "expandable_details": self.expandable_details,
            "actions": [a.to_dict() for a in self.actions],
            "copy_buttons": [
                {"label": c.label, "copy_text": c.copy_text} for c in self.copy_buttons
            ],
            "media_url": self.media_url,
            "show_caption_above_media": self.show_caption_above_media,
            "effect": self.effect,
            "tts_policy": self.tts_policy,
            "target_surfaces": list(self.target_surfaces),
            "escalate_after_s": self.escalate_after_s,
            "fallback_policy": self.fallback_policy,
        }

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> NotificationEnvelope:
        return cls(
            id=str(data.get("id") or uuid.uuid4().hex),
            idempotency_key=data.get("idempotency_key"),
            topic=str(data.get("topic") or "assistant"),
            category=str(data.get("category") or "general"),
            triage_tier=str(data.get("triage_tier") or "normal"),
            silent=bool(data.get("silent", False)),
            live_card_scope=data.get("live_card_scope"),
            draft_stream_id=data.get("draft_stream_id"),
            checklist_items=tuple(
                ChecklistItemSpec(
                    id=str(i["id"]),
                    text=str(i["text"]),
                    checked=bool(i.get("checked", False)),
                    parse_mode=i.get("parse_mode", "HTML"),
                )
                for i in (data.get("checklist_items") or ())
            ),
            title=data.get("title"),
            message=str(data["message"]),
            parse_mode=str(data.get("parse_mode") or "HTML"),
            tag=data.get("tag"),
            replace_tag=data.get("replace_tag"),
            occurrence_count=int(data.get("occurrence_count", 1)),
            expandable_details=data.get("expandable_details"),
            actions=tuple(
                NotifyActionSpec(
                    id=str(a["id"]),
                    label=str(a["label"]),
                    callback_data=a.get("callback_data"),
                    url=a.get("url"),
                    web_app_url=a.get("web_app_url"),
                    destructive=bool(a.get("destructive", False)),
                )
                for a in (data.get("actions") or ())
            ),
            copy_buttons=tuple(
                CopyButtonSpec(label=str(c["label"]), copy_text=str(c["copy_text"]))
                for c in (data.get("copy_buttons") or ())
            ),
            media_url=data.get("media_url"),
            show_caption_above_media=bool(data.get("show_caption_above_media", False)),
            effect=data.get("effect"),
            tts_policy=str(data.get("tts_policy") or "never"),
            target_surfaces=tuple(str(s) for s in (data.get("target_surfaces") or ())),
            escalate_after_s=data.get("escalate_after_s"),
            fallback_policy=str(data.get("fallback_policy") or "companion_and_ntfy"),
        )


def strip_markdown_for_speech(text: str) -> str:
    """Convert Markdown/Telegram HTML text into clean spoken prose for TTS."""
    if not text:
        return ""
    cleaned = _FENCED_RE.sub(" ", enforce_du_form(text))
    cleaned = _RAW_URL_RE.sub("", _MD_LINK_RE.sub(r"\1", cleaned))
    cleaned = html.unescape(_HTML_TAG_RE.sub(" ", _INLINE_CODE_RE.sub(r"\1", cleaned)))
    return _WS_RE.sub(" ", _MD_FMT_RE.sub("", cleaned)).strip()


__all__ = [
    "TRIAGE_TIERS",
    "ChecklistItemSpec",
    "LiveCardSpec",
    "NotificationEnvelope",
    "NotifyActionSpec",
    "serialize_for_companion",
    "serialize_for_launcher",
    "serialize_for_ntfy",
    "serialize_for_telegram",
    "serialize_for_webpush",
    "strip_markdown_for_speech",
]

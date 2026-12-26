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

TRIAGE_TIERS: tuple[str, ...] = ("silent", "ambient", "normal", "digest", "urgent", "critical")
PARSE_MODES: tuple[str, ...] = ("HTML", "Markdown", "PlainText")
TTS_POLICIES: tuple[str, ...] = ("never", "urgent_only", "attention_aware", "always")
TARGET_SURFACES: tuple[str, ...] = (
    "telegram",
    "companion_push",
    "launcher_hud",
    "webpush",
    "ntfy",
    "tts",
)
FALLBACK_POLICIES: tuple[str, ...] = (
    "none",
    "companion_and_ntfy",
    "emergency_telegram",
    "all_available",
)
_ENVELOPE_ALLOWED_KEYS: frozenset[str] = frozenset(
    {
        "id",
        "idempotency_key",
        "topic",
        "category",
        "triage_tier",
        "silent",
        "live_card_scope",
        "draft_stream_id",
        "checklist_items",
        "title",
        "message",
        "parse_mode",
        "tag",
        "replace_tag",
        "occurrence_count",
        "expandable_details",
        "actions",
        "copy_buttons",
        "media_url",
        "camera_entity_id",
        "snapshot_url",
        "privacy_redacted_summary",
        "source_surface",
        "expires_at_ms",
        "show_caption_above_media",
        "effect",
        "tts_policy",
        "target_surfaces",
        "escalate_after_s",
        "fallback_policy",
    }
)
_CHECKLIST_ALLOWED_KEYS: frozenset[str] = frozenset(
    {"id", "text", "checked", "parse_mode"}
)
_ACTION_ALLOWED_KEYS: frozenset[str] = frozenset(
    {"id", "label", "callback_data", "url", "web_app_url", "destructive"}
)
_COPY_BTN_ALLOWED_KEYS: frozenset[str] = frozenset({"label", "copy_text"})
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
    camera_entity_id: str | None = None
    snapshot_url: str | None = None
    privacy_redacted_summary: str | None = None
    source_surface: str | None = None
    expires_at_ms: int | None = None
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
            "camera_entity_id": self.camera_entity_id,
            "snapshot_url": self.snapshot_url,
            "privacy_redacted_summary": self.privacy_redacted_summary,
            "source_surface": self.source_surface,
            "expires_at_ms": self.expires_at_ms,
            "show_caption_above_media": self.show_caption_above_media,
            "effect": self.effect,
            "tts_policy": self.tts_policy,
            "target_surfaces": list(self.target_surfaces),
            "escalate_after_s": self.escalate_after_s,
            "fallback_policy": self.fallback_policy,
        }

    def validate(self) -> list[str]:
        """Validate this envelope against the canonical wire JSON schema contract."""
        return validate_envelope_dict(self.to_dict())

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
            camera_entity_id=data.get("camera_entity_id"),
            snapshot_url=data.get("snapshot_url"),
            privacy_redacted_summary=data.get("privacy_redacted_summary"),
            source_surface=data.get("source_surface"),
            expires_at_ms=int(data["expires_at_ms"]) if data.get("expires_at_ms") is not None else None,
            show_caption_above_media=bool(data.get("show_caption_above_media", False)),
            effect=data.get("effect"),
            tts_policy=str(data.get("tts_policy") or "never"),
            target_surfaces=tuple(str(s) for s in (data.get("target_surfaces") or ())),
            escalate_after_s=data.get("escalate_after_s"),
            fallback_policy=str(data.get("fallback_policy") or "companion_and_ntfy"),
        )


def _is_int(value: Any) -> bool:
    return isinstance(value, int) and not isinstance(value, bool)


def validate_envelope_dict(data: Mapping[str, Any]) -> list[str]:
    """Validate a serialized NotificationEnvelope against notification-envelope.schema.json."""
    errors: list[str] = []
    extra = sorted(k for k in data if k not in _ENVELOPE_ALLOWED_KEYS)
    if extra:
        errors.append(f"Unexpected properties: {', '.join(extra)}")
    for req in ("id", "topic", "triage_tier", "message"):
        val = data.get(req)
        if not isinstance(val, str) or not val:
            errors.append(f"Field '{req}' must be a non-empty string")
    if isinstance(data.get("topic"), str) and data["topic"] not in TOPIC_SLUGS:
        errors.append(f"Invalid topic: {data['topic']!r}")
    if (
        isinstance(data.get("triage_tier"), str)
        and data["triage_tier"] not in TRIAGE_TIERS
    ):
        errors.append(f"Invalid triage_tier: {data['triage_tier']!r}")
    if "category" in data and (
        not isinstance(data["category"], str) or not data["category"]
    ):
        errors.append("Field 'category' must be a non-empty string")
    if "parse_mode" in data and data["parse_mode"] not in PARSE_MODES:
        errors.append(f"Invalid parse_mode: {data['parse_mode']!r}")
    if "tts_policy" in data and data["tts_policy"] not in TTS_POLICIES:
        errors.append(f"Invalid tts_policy: {data['tts_policy']!r}")
    if "fallback_policy" in data and data["fallback_policy"] not in FALLBACK_POLICIES:
        errors.append(f"Invalid fallback_policy: {data['fallback_policy']!r}")
    if "occurrence_count" in data and (
        not _is_int(data["occurrence_count"]) or data["occurrence_count"] < 1
    ):
        errors.append("Field 'occurrence_count' must be an integer >= 1")
    esc = data.get("escalate_after_s")
    if esc is not None and (not _is_int(esc) or esc < 0):
        errors.append("Field 'escalate_after_s' must be null or an integer >= 0")
    if "target_surfaces" in data:
        surfaces = data["target_surfaces"]
        if not isinstance(surfaces, (list, tuple)):
            errors.append("Field 'target_surfaces' must be an array")
        else:
            for s in surfaces:
                if s not in TARGET_SURFACES:
                    errors.append(f"Invalid target_surface: {s!r}")
    for field_name, allowed, req_fields in (
        ("checklist_items", _CHECKLIST_ALLOWED_KEYS, ("id", "text")),
        ("actions", _ACTION_ALLOWED_KEYS, ("id", "label")),
        ("copy_buttons", _COPY_BTN_ALLOWED_KEYS, ("label", "copy_text")),
    ):
        items = data.get(field_name, ())
        if not isinstance(items, (list, tuple)):
            errors.append(f"Field '{field_name}' must be an array")
            continue
        for idx, item in enumerate(items):
            if not isinstance(item, Mapping):
                errors.append(f"{field_name}[{idx}] must be an object")
                continue
            bad = sorted(k for k in item if k not in allowed)
            if bad:
                errors.append(f"{field_name}[{idx}] unexpected: {', '.join(bad)}")
            for rk in req_fields:
                if not isinstance(item.get(rk), str) or not item[rk]:
                    errors.append(
                        f"{field_name}[{idx}].{rk} must be a non-empty string"
                    )
            if field_name == "copy_buttons":
                ct = item.get("copy_text")
                if isinstance(ct, str) and len(ct) > 256:
                    errors.append(f"copy_buttons[{idx}].copy_text exceeds 256 chars")
    return errors


def strip_markdown_for_speech(text: str) -> str:
    """Convert Markdown/Telegram HTML text into clean spoken prose for TTS."""
    if not text:
        return ""
    cleaned = _FENCED_RE.sub(" ", enforce_du_form(text))
    cleaned = _RAW_URL_RE.sub("", _MD_LINK_RE.sub(r"\1", cleaned))
    cleaned = html.unescape(_HTML_TAG_RE.sub(" ", _INLINE_CODE_RE.sub(r"\1", cleaned)))
    return _WS_RE.sub(" ", _MD_FMT_RE.sub("", cleaned)).strip()


__all__ = [
    "FALLBACK_POLICIES",
    "PARSE_MODES",
    "TARGET_SURFACES",
    "TRIAGE_TIERS",
    "TTS_POLICIES",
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
    "validate_envelope_dict",
]

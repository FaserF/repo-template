"""Reusable Bot API 9.x, Companion Push & Launcher HUD notification helpers for FaserF HA integrations."""

from __future__ import annotations

import html
import logging
import re
import uuid
from collections.abc import Iterable, Mapping, Sequence
from typing import Any

logger = logging.getLogger(__name__)

CANONICAL_TOPIC_SLUGS: tuple[str, ...] = (
    "infra",
    "code",
    "smarthome",
    "comms",
    "qa",
    "finance",
    "devices",
    "commute",
    "janitor",
    "assistant",
)
TRIAGE_TIERS: tuple[str, ...] = ("normal", "digest", "urgent")

_FALLBACK_DU_PATTERNS: tuple[tuple[re.Pattern[str], str], ...] = (
    (re.compile(r"\bBitte prüfen Sie\b"), "Bitte prüfe"),
    (re.compile(r"\bBitte beachten Sie\b"), "Bitte beachte"),
    (re.compile(r"\bIhnen\b"), "dir"),
    (re.compile(r"\bIhrer\b"), "deiner"),
    (re.compile(r"\bIhren\b"), "deinen"),
    (re.compile(r"\bIhrem\b"), "deinem"),
    (re.compile(r"\bIhre\b"), "deine"),
    (re.compile(r"\bIhr\b"), "dein"),
    (re.compile(r"\bSie\b"), "du"),
)

_FALLBACK_EFFECTS: dict[str, str] = {
    "fire": "5104841245755180586",
    "thumbs_up": "5107584321108051014",
    "thumbs_down": "5104858069142078462",
    "heart": "5159385139981059251",
    "party": "5046509860389126442",
    "poop": "5046589136895476101",
}


def _normalize_topic_and_tier(topic: str, triage_tier: str) -> tuple[str, str]:
    norm_topic = topic.strip().lower()
    if norm_topic not in CANONICAL_TOPIC_SLUGS:
        logger.debug("Unknown notify topic %r; defaulting to 'assistant'", topic)
        norm_topic = "assistant"
    norm_tier = triage_tier.strip().lower()
    if norm_tier not in TRIAGE_TIERS:
        logger.debug("Unknown triage tier %r; defaulting to 'normal'", triage_tier)
        norm_tier = "normal"
    return norm_topic, norm_tier


def _normalize_du_and_html(text: str) -> str:
    try:
        from faserf_ai_core.telegram import enforce_du_form, markdown_to_telegram_html

        return markdown_to_telegram_html(enforce_du_form(text))
    except ImportError:
        logger.debug(
            "faserf_ai_core unavailable; using standalone Du-Form HTML fallback"
        )
        normalized = text
        for pattern, replacement in _FALLBACK_DU_PATTERNS:
            normalized = pattern.sub(replacement, normalized)
        return html.escape(normalized)


def _normalize_plain_du(text: str) -> str:
    try:
        from faserf_ai_core.notify import strip_markdown_for_speech

        normalized = strip_markdown_for_speech(text)
    except ImportError:
        normalized = text
        for pattern, replacement in _FALLBACK_DU_PATTERNS:
            normalized = pattern.sub(replacement, normalized)
    normalized = re.sub(r"\*\*([^*]+)\*\*", r"\1", normalized)
    normalized = re.sub(r"`([^`]+)`", r"\1", normalized)
    return re.sub(r"<[^>]+>", " ", normalized).strip()


def _render_expandable(summary: str, details: str) -> str:
    try:
        from faserf_ai_core.telegram import render_expandable_block

        return render_expandable_block(summary, details)
    except ImportError:
        return f"<blockquote expandable><b>{html.escape(summary.strip())}</b>\n{html.escape(details.strip())}</blockquote>"


def _collect_actions_from_items(items: Iterable[Any], out: set[str]) -> None:
    for item in items:
        if isinstance(item, str) and item.strip():
            out.add(item.strip())
        elif isinstance(item, Mapping):
            has_uri = bool(item.get("uri") or item.get("url"))
            for key in ("id", "action", "callback_data"):
                raw = item.get(key)
                if isinstance(raw, str) and raw.strip():
                    val = raw.strip()
                    if (
                        key == "action"
                        and val == "URI"
                        and has_uri
                        and not item.get("id")
                    ):
                        continue
                    out.add(val)
        elif isinstance(item, Sequence) and not isinstance(item, str | bytes):
            _collect_actions_from_items(item, out)
        else:
            for attr in ("id", "action", "callback_data"):
                raw_attr = getattr(item, attr, None)
                if isinstance(raw_attr, str) and raw_attr.strip():
                    out.add(raw_attr.strip())


def extract_valid_action_ids(payload: Mapping[str, Any] | None) -> set[str]:
    """Extract all valid action/callback identifiers from ``actions`` and ``inline_keyboard``."""
    if not payload or not isinstance(payload, Mapping):
        return set()
    valid: set[str] = set()
    scopes: list[Mapping[str, Any]] = [payload]
    for sub_key in ("data", "reply_markup"):
        sub = payload.get(sub_key)
        if isinstance(sub, Mapping):
            scopes.append(sub)
    for scope in scopes:
        for field_key in ("actions", "inline_keyboard"):
            items = scope.get(field_key)
            if isinstance(items, Iterable) and not isinstance(
                items, str | bytes | Mapping
            ):
                _collect_actions_from_items(items, valid)
    return valid


def _build_reply_markup(
    copy_buttons: Sequence[Mapping[str, str]] | None,
    *,
    feedback: bool,
    feedback_prefix: str,
) -> dict[str, Any] | None:
    rows: list[list[Any]] = []
    if copy_buttons:
        row = [
            {
                "text": str(i.get("label") or i.get("text") or "Kopieren").strip(),
                "copy_text": {
                    "text": str(i.get("copy_text") or i.get("value") or "").strip()[
                        :256
                    ]
                },
            }
            for i in copy_buttons
            if str(i.get("copy_text") or i.get("value") or "").strip()
        ]
        if row:
            rows.append(row)
    try:
        from faserf_ai_core.telegram import CopyButtonSpec, build_inline_keyboard

        spec_rows = [
            [
                CopyButtonSpec(label=b["text"], copy_text=b["copy_text"]["text"])
                for b in r
            ]
            for r in rows
        ]
        markup = build_inline_keyboard(
            spec_rows,
            include_default_feedback=feedback,
            feedback_prefix=feedback_prefix,
        )
        return markup if markup["inline_keyboard"] else None
    except ImportError:
        if feedback:
            pfx = feedback_prefix.strip(":") or "fb"
            rows.append(
                [
                    {"text": "👍 Hilfreich", "callback_data": f"{pfx}:useful"[:64]},
                    {"text": "⏰ 2h Snooze", "callback_data": f"{pfx}:snooze_2h"[:64]},
                    {"text": "🔇 Weniger", "callback_data": f"{pfx}:less"[:64]},
                ]
            )
        return {"inline_keyboard": rows} if rows else None


def _resolve_effect_id(effect: str | None) -> str | None:
    if not effect:
        return None
    cleaned = effect.strip()
    if cleaned.isdigit():
        return cleaned
    try:
        from faserf_ai_core.telegram import MESSAGE_EFFECTS

        return MESSAGE_EFFECTS.get(cleaned.lower())
    except ImportError:
        return _FALLBACK_EFFECTS.get(cleaned.lower())


def build_bot_api9_notification_payload(
    *,
    message: str,
    title: str | None = None,
    topic: str = "assistant",
    triage_tier: str = "normal",
    tag: str | None = None,
    replace_tag: str | None = None,
    expandable_details: str | None = None,
    copy_buttons: Sequence[Mapping[str, str]] | None = None,
    feedback: bool = False,
    feedback_prefix: str = "fb",
    effect: str | None = None,
    disable_notification: bool | None = None,
) -> dict[str, Any]:
    """Build a normalized Telegram Bot API 9.x notification payload."""
    norm_topic, norm_tier = _normalize_topic_and_tier(topic, triage_tier)
    parts = (
        [f"<b>{_normalize_du_and_html(title.strip())}</b>"]
        if title and title.strip()
        else []
    )
    parts.append(_normalize_du_and_html(message.strip()))
    if expandable_details and expandable_details.strip():
        parts.append(_render_expandable("Details anzeigen", expandable_details))
    silent = (
        (norm_tier == "digest")
        if disable_notification is None
        else (False if norm_tier == "urgent" else bool(disable_notification))
    )
    payload: dict[str, Any] = {
        "topic": norm_topic,
        "triage_tier": norm_tier,
        "parse_mode": "HTML",
        "text": "\n\n".join(parts),
        "disable_notification": silent,
    }
    if tag:
        payload["tag"] = tag.strip()
    if replace_tag:
        payload["replace_tag"] = replace_tag.strip()
    reply_markup = _build_reply_markup(
        copy_buttons, feedback=feedback, feedback_prefix=feedback_prefix
    )
    if reply_markup is not None:
        payload["reply_markup"] = reply_markup
    effect_id = _resolve_effect_id(effect)
    if effect_id:
        payload["message_effect_id"] = effect_id
    return payload


def build_launcher_ws_payload(
    *,
    message: str,
    title: str | None = None,
    notification_id: str | None = None,
    topic: str = "assistant",
    category: str = "general",
    triage_tier: str = "normal",
    silent: bool = False,
    tag: str | None = None,
    replace_tag: str | None = None,
    occurrence_count: int = 1,
    actions: Sequence[Mapping[str, Any]] | None = None,
    reply_markup: Mapping[str, Any] | None = None,
    checklist_items: Sequence[Mapping[str, Any]] | None = None,
    live_card_scope: str | None = None,
    media_url: str | None = None,
) -> dict[str, Any]:
    """Build standardized SmartHome Launcher WebSocket/MQTT HUD notification payload."""
    norm_topic, norm_tier = _normalize_topic_and_tier(topic, triage_tier)
    norm_actions = [
        {
            "id": str(
                i.get("id") or i.get("action") or i.get("callback_data") or ""
            ).strip(),
            "label": str(
                i.get("label") or i.get("title") or i.get("text") or i.get("id") or ""
            ).strip(),
        }
        for i in (actions or ())
        if str(i.get("id") or i.get("action") or i.get("callback_data") or "").strip()
    ]
    payload: dict[str, Any] = {
        "type": "faserf.notification",
        "id": notification_id or uuid.uuid4().hex,
        "topic": norm_topic,
        "category": category.strip().lower() or "general",
        "triage_tier": norm_tier,
        "silent": True if norm_tier == "digest" else bool(silent),
        "title": _normalize_plain_du(title) if title else None,
        "message": _normalize_plain_du(message),
        "tag": tag,
        "replace_tag": replace_tag,
        "occurrence_count": max(1, int(occurrence_count)),
        "actions": norm_actions,
        "checklist_items": [dict(i) for i in (checklist_items or ())],
        "live_card_scope": live_card_scope,
        "media_url": media_url,
    }
    if reply_markup is not None:
        payload["reply_markup"] = dict(reply_markup)
    payload["valid_action_ids"] = sorted(extract_valid_action_ids(payload))
    return payload


def build_companion_push_payload(
    *,
    message: str,
    title: str | None = None,
    topic: str = "assistant",
    triage_tier: str = "normal",
    silent: bool = False,
    tag: str | None = None,
    replace_tag: str | None = None,
    actions: Sequence[Mapping[str, Any]] | None = None,
    media_url: str | None = None,
    click_url: str | None = None,
) -> dict[str, Any]:
    """Build Home Assistant Companion App mobile_app push payload with silent channel support."""
    norm_topic, norm_tier = _normalize_topic_and_tier(topic, triage_tier)
    eff_silent = True if norm_tier == "digest" else bool(silent)
    channel = (
        f"faserf_{norm_topic}_silent"
        if eff_silent
        else (
            f"faserf_{norm_topic}_urgent"
            if norm_tier == "urgent"
            else f"faserf_{norm_topic}"
        )
    )
    data: dict[str, Any] = {
        "group": norm_topic,
        "channel": channel,
        "importance": "low"
        if eff_silent
        else ("high" if norm_tier == "urgent" else "default"),
        "alert_once": eff_silent,
        "push": {
            "sound": "none" if eff_silent else "default",
            "interruption-level": "passive"
            if eff_silent
            else ("critical" if norm_tier == "urgent" else "active"),
        },
    }
    if norm_tier == "urgent" and not eff_silent:
        data["ttl"] = 0
        data["priority"] = "high"
    if replace_tag or tag:
        data["tag"] = (replace_tag or tag or "").strip()
    if media_url:
        data["image"] = media_url
    if click_url:
        data["url"] = data["clickAction"] = click_url
    if actions:
        comp_actions = [
            {
                "action": "URI",
                "title": str(i.get("label") or i.get("title") or "").strip(),
                "uri": str(i.get("url") or i.get("uri")),
                **({"id": str(i["id"])} if i.get("id") else {}),
            }
            if (i.get("url") or i.get("uri"))
            else {
                "action": str(i.get("id") or i.get("action") or "").strip(),
                "title": str(i.get("label") or i.get("title") or "").strip(),
            }
            for i in actions
            if (
                i.get("url")
                or i.get("uri")
                or str(i.get("id") or i.get("action") or "").strip()
            )
        ]
        if comp_actions:
            data["actions"] = comp_actions
    payload: dict[str, Any] = {"message": _normalize_plain_du(message), "data": data}
    if title and title.strip():
        payload["title"] = _normalize_plain_du(title.strip())
    return payload


class FaserfBotApi9NotifyEntity:
    """Base mixin/entity providing normalized Bot API 9.x notifications for HA."""

    default_topic: str = "assistant"
    default_triage_tier: str = "normal"
    default_feedback: bool = False

    def build_notification_payload(
        self,
        message: str,
        title: str | None = None,
        *,
        topic: str | None = None,
        triage_tier: str | None = None,
        tag: str | None = None,
        replace_tag: str | None = None,
        expandable_details: str | None = None,
        copy_buttons: Sequence[Mapping[str, str]] | None = None,
        feedback: bool | None = None,
        feedback_prefix: str = "fb",
        effect: str | None = None,
        disable_notification: bool | None = None,
    ) -> dict[str, Any]:
        """Build a Bot API 9.x payload using entity defaults for omitted fields."""
        return build_bot_api9_notification_payload(
            message=message,
            title=title,
            topic=topic or self.default_topic,
            triage_tier=triage_tier or self.default_triage_tier,
            tag=tag,
            replace_tag=replace_tag,
            expandable_details=expandable_details,
            copy_buttons=copy_buttons,
            feedback=self.default_feedback if feedback is None else feedback,
            feedback_prefix=feedback_prefix,
            effect=effect,
            disable_notification=disable_notification,
        )

    async def _async_dispatch_payload(self, payload: dict[str, Any]) -> None:
        raise NotImplementedError("Subclasses must implement _async_dispatch_payload")  # noqa: stub

    async def async_send_message(
        self, message: str = "", title: str | None = None, **kwargs: Any
    ) -> dict[str, Any]:
        """Home Assistant notify entity entrypoint sending a Bot API 9.x payload."""
        d = dict(kwargs.get("data") or {})
        payload = self.build_notification_payload(
            message=message,
            title=title,
            topic=d.get("topic") or kwargs.get("topic"),
            triage_tier=d.get("triage_tier") or kwargs.get("triage_tier"),
            tag=d.get("tag") or kwargs.get("tag"),
            replace_tag=d.get("replace_tag") or kwargs.get("replace_tag"),
            expandable_details=d.get("expandable_details")
            or kwargs.get("expandable_details"),
            copy_buttons=d.get("copy_buttons") or kwargs.get("copy_buttons"),
            feedback=d.get("feedback", kwargs.get("feedback")),
            feedback_prefix=str(
                d.get("feedback_prefix") or kwargs.get("feedback_prefix") or "fb"
            ),
            effect=d.get("effect") or kwargs.get("effect"),
            disable_notification=d.get(
                "disable_notification", kwargs.get("disable_notification")
            ),
        )
        await self._async_dispatch_payload(payload)
        return payload


__all__ = [
    "CANONICAL_TOPIC_SLUGS",
    "TRIAGE_TIERS",
    "FaserfBotApi9NotifyEntity",
    "build_bot_api9_notification_payload",
    "build_companion_push_payload",
    "build_launcher_ws_payload",
    "extract_valid_action_ids",
]

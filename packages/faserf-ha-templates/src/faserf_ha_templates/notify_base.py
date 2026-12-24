"""Reusable Bot API 9.x notification entity base for FaserF Home Assistant integrations."""

from __future__ import annotations

import html
import logging
import re
from collections.abc import Mapping, Sequence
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


def _render_expandable(summary: str, details: str) -> str:
    try:
        from faserf_ai_core.telegram import render_expandable_block

        return render_expandable_block(summary, details)
    except ImportError:
        return (
            f"<blockquote expandable><b>{html.escape(summary.strip())}</b>\n"
            f"{html.escape(details.strip())}</blockquote>"
        )


def _build_reply_markup(
    copy_buttons: Sequence[Mapping[str, str]] | None,
    *,
    feedback: bool,
    feedback_prefix: str,
) -> dict[str, Any] | None:
    rows: list[list[Any]] = []
    if copy_buttons:
        row: list[dict[str, Any]] = []
        for item in copy_buttons:
            label = str(item.get("label") or item.get("text") or "Kopieren").strip()
            copy_text = str(item.get("copy_text") or item.get("value") or "").strip()
            if copy_text:
                row.append({"text": label, "copy_text": {"text": copy_text[:256]}})
        if row:
            rows.append(row)

    try:
        from faserf_ai_core.telegram import CopyButtonSpec, build_inline_keyboard

        spec_rows = [
            [
                CopyButtonSpec(
                    label=b["text"],
                    copy_text=b["copy_text"]["text"],
                )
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
            prefix = feedback_prefix.strip(":") or "fb"
            rows.append(
                [
                    {"text": "👍 Hilfreich", "callback_data": f"{prefix}:useful"[:64]},
                    {
                        "text": "⏰ 2h Snooze",
                        "callback_data": f"{prefix}:snooze_2h"[:64],
                    },
                    {"text": "🔇 Weniger", "callback_data": f"{prefix}:less"[:64]},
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
    norm_topic = topic.strip().lower()
    if norm_topic not in CANONICAL_TOPIC_SLUGS:
        logger.debug("Unknown notify topic %r; defaulting to 'assistant'", topic)
        norm_topic = "assistant"

    norm_tier = triage_tier.strip().lower()
    if norm_tier not in TRIAGE_TIERS:
        logger.debug("Unknown triage tier %r; defaulting to 'normal'", triage_tier)
        norm_tier = "normal"

    parts: list[str] = []
    if title and title.strip():
        parts.append(f"<b>{_normalize_du_and_html(title.strip())}</b>")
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
        copy_buttons,
        feedback=feedback,
        feedback_prefix=feedback_prefix,
    )
    if reply_markup is not None:
        payload["reply_markup"] = reply_markup

    effect_id = _resolve_effect_id(effect)
    if effect_id:
        payload["message_effect_id"] = effect_id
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
        """Override in concrete HA notify entities to send ``payload`` upstream."""
        raise NotImplementedError("Subclasses must implement _async_dispatch_payload")

    async def async_send_message(
        self,
        message: str = "",
        title: str | None = None,
        **kwargs: Any,
    ) -> dict[str, Any]:
        """Home Assistant notify entity entrypoint sending a Bot API 9.x payload."""
        data = dict(kwargs.get("data") or {})
        payload = self.build_notification_payload(
            message=message,
            title=title,
            topic=data.get("topic") or kwargs.get("topic"),
            triage_tier=data.get("triage_tier") or kwargs.get("triage_tier"),
            tag=data.get("tag") or kwargs.get("tag"),
            replace_tag=data.get("replace_tag") or kwargs.get("replace_tag"),
            expandable_details=data.get("expandable_details")
            or kwargs.get("expandable_details"),
            copy_buttons=data.get("copy_buttons") or kwargs.get("copy_buttons"),
            feedback=data.get("feedback", kwargs.get("feedback")),
            feedback_prefix=str(
                data.get("feedback_prefix") or kwargs.get("feedback_prefix") or "fb"
            ),
            effect=data.get("effect") or kwargs.get("effect"),
            disable_notification=data.get(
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
]

"""Multi-surface serializers for canonical NotificationEnvelope objects."""

from __future__ import annotations

from collections.abc import Sequence
from typing import TYPE_CHECKING, Any

from ..telegram.bot_api9 import (
    MESSAGE_EFFECTS,
    ActionButtonSpec,
    build_inline_keyboard,
)
from ..telegram.html_renderer import (
    enforce_du_form,
    markdown_to_telegram_html,
    render_expandable_block,
    render_live_card,
)
from ..topics import get_topic_spec

if TYPE_CHECKING:
    from .envelope import NotificationEnvelope


def _effective_silent(env: NotificationEnvelope, override: bool | None) -> bool:
    if override is not None:
        return bool(override)
    return True if env.normalized_tier() == "digest" else bool(env.silent)


def serialize_for_telegram(
    env: NotificationEnvelope,
    *,
    silent_override: bool | None = None,
    include_feedback: bool = False,
) -> dict[str, Any]:
    """Serialize envelope for AegisBot / Telegram Bot API 9.x delivery."""
    topic, tier = env.normalized_topic(), env.normalized_tier()
    silent = _effective_silent(env, silent_override)
    if env.live_card is not None:
        badge = env.live_card.badge or get_topic_spec(topic).badge
        text = render_live_card(
            badge=badge,
            title=env.title or get_topic_spec(topic).title,
            lead=env.message,
            metrics=env.live_card.metrics,
            expandable_details=env.expandable_details,
            occurrence_count=max(1, env.occurrence_count),
            footer_html=env.live_card.footer_html,
        )
    else:
        suffix = (
            f" <code>×{env.occurrence_count}</code>" if env.occurrence_count > 1 else ""
        )
        parts: list[str] = []
        if env.title and env.title.strip():
            parts.append(
                f"<b>{markdown_to_telegram_html(enforce_du_form(env.title.strip()))}</b>{suffix}"
            )
        parts.append(markdown_to_telegram_html(enforce_du_form(env.message.strip())))
        if env.expandable_details and env.expandable_details.strip():
            parts.append(
                render_expandable_block("Details anzeigen", env.expandable_details)
            )
        text = "\n\n".join(parts)

    rows: list[Sequence[Any]] = []
    if env.actions:
        rows.append(
            [
                ActionButtonSpec(
                    label=a.label,
                    callback_data=(a.callback_data or a.id)
                    if not (a.url or a.web_app_url)
                    else None,
                    url=a.url,
                    web_app_url=a.web_app_url,
                )
                for a in env.actions
            ]
        )
    if env.copy_buttons:
        rows.append(list(env.copy_buttons))
    markup = build_inline_keyboard(
        rows, feedback_category=env.category if include_feedback else None
    )
    payload: dict[str, Any] = {
        "id": env.id,
        "topic": topic,
        "category": env.category,
        "triage_tier": tier,
        "parse_mode": "HTML",
        "text": text,
        "disable_notification": silent,
        "show_caption_above_media": env.show_caption_above_media,
    }
    scope = env.live_card_scope or (env.live_card.scope if env.live_card else None)
    for key, val in (
        ("idempotency_key", env.idempotency_key),
        ("tag", env.tag),
        ("replace_tag", env.replace_tag),
        ("live_card_scope", scope),
        ("draft_stream_id", env.draft_stream_id),
        ("media_url", env.media_url),
    ):
        if val:
            payload[key] = val
    if env.checklist_items:
        payload["checklist_items"] = [i.to_dict() for i in env.checklist_items]
    if markup["inline_keyboard"]:
        payload["reply_markup"] = markup
    if env.effect:
        eff = env.effect.strip()
        eff_id = eff if eff.isdigit() else MESSAGE_EFFECTS.get(eff.lower())
        if eff_id:
            payload["message_effect_id"] = eff_id
    return payload


def serialize_for_companion(
    env: NotificationEnvelope, *, silent_override: bool | None = None
) -> dict[str, Any]:
    """Serialize envelope for Home Assistant Companion App mobile_app push."""
    from .envelope import strip_markdown_for_speech

    topic, tier = env.normalized_topic(), env.normalized_tier()
    silent = _effective_silent(env, silent_override)
    channel = (
        f"faserf_{topic}_silent"
        if silent
        else (f"faserf_{topic}_urgent" if tier == "urgent" else f"faserf_{topic}")
    )
    data: dict[str, Any] = {
        "group": topic,
        "channel": channel,
        "importance": "low" if silent else ("high" if tier == "urgent" else "default"),
        "alert_once": silent or env.occurrence_count > 1,
        "push": {
            "sound": "none" if silent else "default",
            "interruption-level": "passive"
            if silent
            else ("critical" if tier == "urgent" else "active"),
        },
    }
    if tier == "urgent" and not silent:
        data["ttl"] = 0
        data["priority"] = "high"
    if env.tag or env.replace_tag:
        data["tag"] = env.replace_tag or env.tag
    if env.media_url:
        data["image"] = env.media_url
    if env.actions:
        data["actions"] = [
            {"action": a.id, "title": a.label, **({"uri": a.url} if a.url else {})}
            for a in env.actions
        ]
    out: dict[str, Any] = {
        "message": strip_markdown_for_speech(env.message),
        "data": data,
    }
    if env.title:
        out["title"] = enforce_du_form(env.title)
    return out


def serialize_for_launcher(
    env: NotificationEnvelope, *, silent_override: bool | None = None
) -> dict[str, Any]:
    """Serialize envelope for SmartHome Launcher WebSocket / MQTT HUD."""
    from .envelope import strip_markdown_for_speech

    out = env.to_dict()
    out["type"] = "faserf.notification"
    out["silent"] = _effective_silent(env, silent_override)
    out["speech_text"] = (
        strip_markdown_for_speech(
            f"{env.title}. {env.message}" if env.title else env.message
        )
        if env.tts_policy != "never"
        else ""
    )
    return out


def serialize_for_webpush(
    env: NotificationEnvelope, *, silent_override: bool | None = None
) -> dict[str, Any]:
    """Serialize envelope for VAPID WebPush ServiceWorker notifications."""
    from .envelope import strip_markdown_for_speech

    silent = _effective_silent(env, silent_override)
    tier = env.normalized_tier()
    return {
        "title": enforce_du_form(
            env.title or get_topic_spec(env.normalized_topic()).title
        ),
        "body": strip_markdown_for_speech(env.message),
        "tag": env.replace_tag or env.tag or env.id,
        "renotify": not silent and tier == "urgent",
        "silent": silent,
        "requireInteraction": tier == "urgent" and not silent,
        "actions": [{"action": a.id, "title": a.label} for a in env.actions],
        "data": {
            "id": env.id,
            "topic": env.normalized_topic(),
            "category": env.category,
        },
    }


def serialize_for_ntfy(
    env: NotificationEnvelope,
    *,
    ntfy_topic: str = "faserf-alerts",
    silent_override: bool | None = None,
) -> dict[str, Any]:
    """Serialize envelope for ntfy / UnifiedPush wake & fallback delivery."""
    from .envelope import strip_markdown_for_speech

    silent = _effective_silent(env, silent_override)
    priority = 2 if silent else (5 if env.normalized_tier() == "urgent" else 3)
    payload: dict[str, Any] = {
        "topic": ntfy_topic,
        "title": enforce_du_form(
            env.title or get_topic_spec(env.normalized_topic()).title
        ),
        "message": strip_markdown_for_speech(env.message),
        "priority": priority,
        "tags": [env.normalized_topic(), env.category],
    }
    if env.media_url:
        payload["attach"] = env.media_url
    return payload

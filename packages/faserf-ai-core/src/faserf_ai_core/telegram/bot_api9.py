"""Telegram Bot API 9.x inline keyboards, copy_text buttons, live drafts, checklists & reactions."""

from __future__ import annotations

from collections.abc import Sequence
from dataclasses import dataclass
from typing import Any

from .live_features import (
    STANDARD_FEEDBACK_ACTIONS,
    build_autopilot_buttons,
    build_checklist_payload,
    build_feedback_callback,
    build_feedback_row,
    build_media_caption_payload,
    build_send_message_draft,
)


@dataclass(frozen=True, slots=True)
class CopyButtonSpec:
    """Inline button copying text to the user's clipboard (Bot API 9.x copy_text)."""

    label: str
    copy_text: str


@dataclass(frozen=True, slots=True)
class ActionButtonSpec:
    """Inline button triggering callback_data, external URL, or Mini App web_app."""

    label: str
    callback_data: str | None = None
    url: str | None = None
    web_app_url: str | None = None


ButtonSpec = CopyButtonSpec | ActionButtonSpec | dict[str, Any]

DEFAULT_FEEDBACK_BUTTONS: tuple[tuple[str, str], ...] = (
    ("👍 Hilfreich", "useful"),
    ("⏰ 2h Snooze", "snooze_2h"),
    ("🔇 Weniger", "less"),
)

MESSAGE_EFFECTS: dict[str, str] = {
    "fire": "5104841245755180586",
    "thumbs_up": "5107584321108051014",
    "thumbs_down": "5104858069142078462",
    "heart": "5159385139981059251",
    "party": "5046509860389126442",
    "poop": "5046589136895476101",
}


def _encode_button(btn: ButtonSpec) -> dict[str, Any]:
    if isinstance(btn, CopyButtonSpec):
        return {
            "text": btn.label,
            "copy_text": {"text": btn.copy_text[:256]},
        }
    if isinstance(btn, ActionButtonSpec):
        payload: dict[str, Any] = {"text": btn.label}
        if btn.callback_data is not None:
            payload["callback_data"] = btn.callback_data[:64]
        elif btn.url is not None:
            payload["url"] = btn.url
        elif btn.web_app_url is not None:
            payload["web_app"] = {"url": btn.web_app_url}
        else:
            raise ValueError(
                f"ActionButtonSpec {btn.label!r} requires callback_data, url, or web_app_url"
            )
        return payload
    return dict(btn)


def build_inline_keyboard(
    rows: Sequence[Sequence[ButtonSpec]],
    include_default_feedback: bool = False,
    feedback_prefix: str = "fb",
    *,
    feedback_category: str | None = None,
    autopilot_undo_id: str | None = None,
    autopilot_block_pattern: str | None = None,
) -> dict[str, Any]:
    """Build a Telegram ``reply_markup`` dict with optional feedback & autopilot rows."""
    encoded_rows: list[list[dict[str, Any]]] = []
    for row in rows:
        encoded = [_encode_button(btn) for btn in row]
        if encoded:
            encoded_rows.append(encoded)

    autopilot_row = build_autopilot_buttons(
        action_id=autopilot_undo_id,
        pattern_id=autopilot_block_pattern,
    )
    if autopilot_row:
        encoded_rows.append(autopilot_row)

    if feedback_category is not None:
        encoded_rows.append(
            build_feedback_row(feedback_category, prefix=feedback_prefix)
        )
    elif include_default_feedback:
        prefix = feedback_prefix.strip(":") or "fb"
        encoded_rows.append(
            [
                {"text": label, "callback_data": f"{prefix}:{action}"[:64]}
                for label, action in DEFAULT_FEEDBACK_BUTTONS
            ]
        )
    return {"inline_keyboard": encoded_rows}


def build_reaction_payload(
    chat_id: int | str,
    message_id: int,
    emoji: str,
    *,
    is_big: bool = False,
) -> dict[str, Any]:
    """Build Telegram ``setMessageReaction`` payload."""
    return {
        "chat_id": chat_id,
        "message_id": int(message_id),
        "reaction": [{"type": "emoji", "emoji": emoji}],
        "is_big": bool(is_big),
    }


__all__ = [
    "DEFAULT_FEEDBACK_BUTTONS",
    "MESSAGE_EFFECTS",
    "STANDARD_FEEDBACK_ACTIONS",
    "ActionButtonSpec",
    "CopyButtonSpec",
    "build_autopilot_buttons",
    "build_checklist_payload",
    "build_feedback_callback",
    "build_feedback_row",
    "build_inline_keyboard",
    "build_media_caption_payload",
    "build_reaction_payload",
    "build_send_message_draft",
]

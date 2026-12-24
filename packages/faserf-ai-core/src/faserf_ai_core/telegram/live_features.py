"""Telegram Bot API 9.x Dec 2026 live drafts, checklists, media captioning & callbacks."""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from typing import Any

STANDARD_FEEDBACK_ACTIONS: tuple[tuple[str, str], ...] = (
    ("👍 Hilfreich", "up"),
    ("⏰ 2h Snooze", "snooze_2h"),
    ("🔇 Weniger", "less"),
)


def build_feedback_callback(
    action: str,
    category: str = "general",
    *,
    prefix: str = "fb",
) -> str:
    """Format a standardized ``fb:<action>:<category>`` callback (max 64 bytes)."""
    clean_prefix = prefix.strip(":") or "fb"
    clean_action = action.strip(":") or "up"
    clean_cat = category.strip().lower().replace(":", "_") or "general"
    return f"{clean_prefix}:{clean_action}:{clean_cat}"[:64]


def build_feedback_row(
    category: str = "general",
    *,
    prefix: str = "fb",
) -> list[dict[str, str]]:
    """Build standardized Bot API 9.x feedback row ``fb:<action>:<category>``."""
    return [
        {
            "text": label,
            "callback_data": build_feedback_callback(action, category, prefix=prefix),
        }
        for label, action in STANDARD_FEEDBACK_ACTIONS
    ]


def build_autopilot_buttons(
    *,
    action_id: str | None = None,
    pattern_id: str | None = None,
    undo_label: str = "↩️ Rückgängig",
    block_label: str = "🚫 Muster blockieren",
) -> list[dict[str, str]]:
    """Build ``autopilot:undo:<action_id>`` and ``autopilot:block:<pattern_id>`` buttons."""
    buttons: list[dict[str, str]] = []
    if action_id and action_id.strip():
        clean_id = action_id.strip().replace(" ", "_")
        buttons.append(
            {"text": undo_label, "callback_data": f"autopilot:undo:{clean_id}"[:64]}
        )
    if pattern_id and pattern_id.strip():
        clean_pat = pattern_id.strip().replace(" ", "_")
        buttons.append(
            {"text": block_label, "callback_data": f"autopilot:block:{clean_pat}"[:64]}
        )
    return buttons


def build_send_message_draft(
    chat_id: int | str,
    text: str,
    *,
    draft_id: str | int | None = None,
    message_thread_id: int | None = None,
    parse_mode: str = "HTML",
    disable_notification: bool = True,
    show_caption_above_media: bool = False,
    business_connection_id: str | None = None,
) -> dict[str, Any]:
    """Build Dec 2026 Bot API 9.x native ``sendMessageDraft`` streaming payload."""
    payload: dict[str, Any] = {
        "method": "sendMessageDraft",
        "chat_id": chat_id,
        "text": text,
        "parse_mode": parse_mode,
        "disable_notification": bool(disable_notification),
    }
    if draft_id is not None:
        payload["draft_id"] = str(draft_id)
    if message_thread_id is not None:
        payload["message_thread_id"] = int(message_thread_id)
    if show_caption_above_media:
        payload["show_caption_above_media"] = True
    if business_connection_id:
        payload["business_connection_id"] = business_connection_id
    return payload


def _normalize_checklist_task(item: Any, index: int) -> dict[str, Any]:
    if isinstance(item, Mapping):
        raw_id = item.get("id", index)
        text = str(item.get("text") or "").strip()
        checked = bool(item.get("checked", item.get("is_completed", False)))
        parse_mode = item.get("parse_mode", "HTML")
    else:
        raw_id = getattr(item, "id", index)
        text = str(getattr(item, "text", item)).strip()
        checked = bool(getattr(item, "checked", getattr(item, "is_completed", False)))
        parse_mode = getattr(item, "parse_mode", "HTML")

    task: dict[str, Any] = {
        "id": int(raw_id) if str(raw_id).isdigit() else str(raw_id),
        "text": text,
        "is_completed": checked,
    }
    if parse_mode:
        task["parse_mode"] = str(parse_mode)
    return task


def build_checklist_payload(
    chat_id: int | str,
    title: str,
    items: Sequence[Any],
    *,
    message_id: int | None = None,
    message_thread_id: int | None = None,
    parse_mode: str = "HTML",
    others_can_add_tasks: bool = False,
    others_can_mark_tasks_as_done: bool = True,
    disable_notification: bool = False,
    reply_markup: Mapping[str, Any] | None = None,
) -> dict[str, Any]:
    """Build Bot API 9.x ``sendChecklist`` or ``editMessageChecklist`` payload."""
    tasks = [
        _normalize_checklist_task(item, idx) for idx, item in enumerate(items, start=1)
    ]
    checklist: dict[str, Any] = {
        "title": title.strip(),
        "parse_mode": parse_mode,
        "tasks": tasks,
        "others_can_add_tasks": bool(others_can_add_tasks),
        "others_can_mark_tasks_as_done": bool(others_can_mark_tasks_as_done),
    }
    is_edit = message_id is not None
    payload: dict[str, Any] = {
        "method": "editMessageChecklist" if is_edit else "sendChecklist",
        "chat_id": chat_id,
        "checklist": checklist,
    }
    if is_edit and message_id is not None:
        payload["message_id"] = int(message_id)
    else:
        payload["disable_notification"] = bool(disable_notification)
        if message_thread_id is not None:
            payload["message_thread_id"] = int(message_thread_id)
    if reply_markup is not None:
        payload["reply_markup"] = dict(reply_markup)
    return payload


def build_media_caption_payload(
    chat_id: int | str,
    media_url: str,
    *,
    caption: str | None = None,
    media_field: str = "photo",
    show_caption_above_media: bool = False,
    message_thread_id: int | None = None,
    parse_mode: str = "HTML",
    disable_notification: bool = False,
    reply_markup: Mapping[str, Any] | None = None,
) -> dict[str, Any]:
    """Build Bot API 9.x media payload with ``show_caption_above_media`` support."""
    field_key = (
        media_field if media_field in {"photo", "video", "animation"} else "photo"
    )
    method_map = {
        "photo": "sendPhoto",
        "video": "sendVideo",
        "animation": "sendAnimation",
    }
    payload: dict[str, Any] = {
        "method": method_map[field_key],
        "chat_id": chat_id,
        field_key: media_url,
        "parse_mode": parse_mode,
        "show_caption_above_media": bool(show_caption_above_media),
        "disable_notification": bool(disable_notification),
    }
    if caption:
        payload["caption"] = caption
    if message_thread_id is not None:
        payload["message_thread_id"] = int(message_thread_id)
    if reply_markup is not None:
        payload["reply_markup"] = dict(reply_markup)
    return payload


__all__ = [
    "STANDARD_FEEDBACK_ACTIONS",
    "build_autopilot_buttons",
    "build_checklist_payload",
    "build_feedback_callback",
    "build_feedback_row",
    "build_media_caption_payload",
    "build_send_message_draft",
]

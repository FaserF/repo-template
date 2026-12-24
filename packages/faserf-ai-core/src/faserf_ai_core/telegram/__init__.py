"""Telegram Bot API 9.x HTML rendering, inline keyboards, streaming drafts, checklists & auto-pins."""

from __future__ import annotations

from .auto_pins import (
    PinnedDashboardSpec,
    compute_dashboard_hash,
    render_pinned_dashboard,
    should_update_pin,
)
from .bot_api9 import (
    DEFAULT_FEEDBACK_BUTTONS,
    MESSAGE_EFFECTS,
    STANDARD_FEEDBACK_ACTIONS,
    ActionButtonSpec,
    CopyButtonSpec,
    build_autopilot_buttons,
    build_checklist_payload,
    build_feedback_callback,
    build_feedback_row,
    build_inline_keyboard,
    build_media_caption_payload,
    build_reaction_payload,
    build_send_message_draft,
)
from .draft_stream import DraftStreamBudgeter
from .html_renderer import (
    enforce_du_form,
    markdown_to_telegram_html,
    render_expandable_block,
    render_live_card,
)

__all__ = [
    "DEFAULT_FEEDBACK_BUTTONS",
    "MESSAGE_EFFECTS",
    "STANDARD_FEEDBACK_ACTIONS",
    "ActionButtonSpec",
    "CopyButtonSpec",
    "DraftStreamBudgeter",
    "PinnedDashboardSpec",
    "build_autopilot_buttons",
    "build_checklist_payload",
    "build_feedback_callback",
    "build_feedback_row",
    "build_inline_keyboard",
    "build_media_caption_payload",
    "build_reaction_payload",
    "build_send_message_draft",
    "compute_dashboard_hash",
    "enforce_du_form",
    "markdown_to_telegram_html",
    "render_expandable_block",
    "render_live_card",
    "render_pinned_dashboard",
    "should_update_pin",
]

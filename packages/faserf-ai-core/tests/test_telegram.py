"""Unit tests for faserf_ai_core.telegram modules."""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator

from faserf_ai_core.telegram import (
    MESSAGE_EFFECTS,
    ActionButtonSpec,
    CopyButtonSpec,
    DraftStreamBudgeter,
    PinnedDashboardSpec,
    build_autopilot_buttons,
    build_checklist_payload,
    build_feedback_row,
    build_inline_keyboard,
    build_media_caption_payload,
    build_reaction_payload,
    build_send_message_draft,
    enforce_du_form,
    markdown_to_telegram_html,
    render_expandable_block,
    render_live_card,
    render_pinned_dashboard,
    should_update_pin,
)


def test_du_form_and_markdown_html_renderer() -> None:
    src = "Bitte prüfen Sie Ihre Konfig (`Sie` bleibt im Code) und https://example.org/Ihre"
    out = enforce_du_form(src)
    assert "Bitte prüfe deine Konfig" in out
    assert "(`Sie` bleibt im Code)" in out
    assert "https://example.org/Ihre" in out

    prep = enforce_du_form(
        "Das ist für Sie, gegen Sie, ohne Sie, um Sie, durch Sie, an Sie, auf Sie, über Sie und unter Sie. Für Sie bereit!"
    )
    assert "für dich" in prep
    assert "gegen dich" in prep
    assert "ohne dich" in prep
    assert "um dich" in prep
    assert "durch dich" in prep
    assert "an dich" in prep
    assert "auf dich" in prep
    assert "über dich" in prep
    assert "unter dich" in prep
    assert "Für dich bereit!" in prep
    assert " du," not in prep
    assert " du " not in prep

    md = (
        "**Status** <ok> & bereit\n"
        "<blockquote expandable>Log <entry> & *detail*</blockquote>\n"
        "`echo hi`"
    )
    rendered = markdown_to_telegram_html(md)
    assert "<b>Status</b> &lt;ok&gt; &amp; bereit" in rendered
    assert (
        "<blockquote expandable>Log &lt;entry&gt; &amp; <i>detail</i></blockquote>"
        in rendered
    )
    assert "<code>echo hi</code>" in rendered

    block = render_expandable_block("Mehr Details", "Zeile 1 <a&b>")
    assert (
        block
        == "<blockquote expandable><b>Mehr Details</b>\nZeile 1 &lt;a&amp;b&gt;</blockquote>"
    )

    card = render_live_card(
        badge="🛡️ Infra",
        title="Health Check",
        lead="Bitte prüfen Sie Ihren Knoten.",
        metrics=[("CPU", "12%")],
        expandable_details="Service ok",
        occurrence_count=3,
    )
    assert "×3" in card
    assert "Bitte prüfe deinen Knoten." in card
    assert "<blockquote expandable>" in card


def test_bot_api9_keyboards_effects_and_reactions() -> None:
    kb = build_inline_keyboard(
        [
            [
                CopyButtonSpec("Kopieren", "docker compose up -d"),
                ActionButtonSpec("Bestätigen", callback_data="act:confirm"),
            ],
            [ActionButtonSpec("Mini App", web_app_url="https://example.org/app")],
        ],
        include_default_feedback=True,
        feedback_prefix="fb1",
    )
    rows = kb["inline_keyboard"]
    assert len(rows) == 3
    assert rows[0][0]["copy_text"] == {"text": "docker compose up -d"}
    assert rows[0][1]["callback_data"] == "act:confirm"
    assert rows[1][0]["web_app"] == {"url": "https://example.org/app"}
    assert [b["text"] for b in rows[2]] == [
        "👍 Hilfreich",
        "⏰ 2h Snooze",
        "🔇 Weniger",
    ]
    assert rows[2][0]["callback_data"] == "fb1:useful"

    assert "fire" in MESSAGE_EFFECTS
    reaction = build_reaction_payload(123, 456, "👍", is_big=True)
    assert reaction == {
        "chat_id": 123,
        "message_id": 456,
        "reaction": [{"type": "emoji", "emoji": "👍"}],
        "is_big": True,
    }


def test_draft_stream_budgeter_and_fallback() -> None:
    now_ms = 0
    budgeter = DraftStreamBudgeter(
        min_interval_ms=450, min_char_delta=10, clock_ms=lambda: now_ms
    )
    assert budgeter.should_emit("Hello") is True
    budgeter.record_emit("Hello")

    now_ms = 200
    assert budgeter.should_emit("Hello world, more text") is False
    now_ms = 500
    assert budgeter.should_emit("Hello!") is False
    assert budgeter.should_emit("Hello world, more text") is True

    drafts: list[str] = []
    edits: list[str] = []
    deleted: list[int | str] = []
    budgeter2 = DraftStreamBudgeter(min_interval_ms=0, min_char_delta=1)
    budgeter2.register_progress_message(77)

    async def _gen() -> AsyncIterator[str]:
        yield "First chunk"
        yield " second chunk"

    async def _fail_draft(text: str) -> None:
        drafts.append(text)
        raise RuntimeError("unsupported")

    async def _edit(text: str) -> None:
        edits.append(text)

    async def _delete(msg_id: int | str) -> None:
        deleted.append(msg_id)

    final = asyncio.run(
        budgeter2.stream_with_fallback(
            _gen(),
            send_draft=_fail_draft,
            edit_message=_edit,
            delete_message=_delete,
        )
    )
    assert final == "First chunk second chunk"
    assert len(drafts) == 1
    assert edits[-1] == final
    assert deleted == [77]


def test_auto_pins_hash_ignores_volatile_timestamps() -> None:
    spec_a = PinnedDashboardSpec(
        badge="🛡️ Infra",
        title="Fleet Status",
        summary="Alle Dienste laufen.",
        metrics=[("OK", "12/12")],
        alerts=["Backup fertig"],
        updated_at="2026-12-23T10:00:00Z",
    )
    spec_b = PinnedDashboardSpec(
        badge="🛡️ Infra",
        title="Fleet Status",
        summary="Alle Dienste laufen.",
        metrics=[("OK", "12/12")],
        alerts=["Backup fertig"],
        updated_at="2026-12-23T11:45:12Z",
    )
    html_a = render_pinned_dashboard(spec_a)
    html_b = render_pinned_dashboard(spec_b)
    changed_first, hash_a = should_update_pin(None, html_a)
    changed_second, hash_b = should_update_pin(hash_a, html_b)
    assert changed_first is True
    assert changed_second is False
    assert hash_a == hash_b

    spec_c = PinnedDashboardSpec(
        badge="🛡️ Infra",
        title="Fleet Status",
        summary="Ein Dienst startet neu.",
        metrics=[("OK", "11/12")],
        updated_at="2026-12-23T11:45:12Z",
    )
    changed_third, _ = should_update_pin(hash_a, render_pinned_dashboard(spec_c))
    assert changed_third is True


def test_dec2026_bot_api9_draft_checklist_media_and_callbacks() -> None:
    draft = build_send_message_draft(
        -100123,
        "Streaming...",
        draft_id="dr-9",
        message_thread_id=7,
        show_caption_above_media=True,
    )
    assert draft["method"] == "sendMessageDraft"
    assert draft["draft_id"] == "dr-9"
    assert draft["message_thread_id"] == 7
    assert draft["show_caption_above_media"] is True
    assert draft["disable_notification"] is True

    send_cl = build_checklist_payload(
        -100123,
        "Deployment Schritte",
        [
            {"id": "1", "text": "Backup", "checked": True},
            {"id": "2", "text": "Rollout"},
        ],
        message_thread_id=7,
    )
    assert send_cl["method"] == "sendChecklist"
    assert send_cl["checklist"]["tasks"][0]["is_completed"] is True
    assert send_cl["checklist"]["tasks"][1]["is_completed"] is False

    edit_cl = build_checklist_payload(
        -100123,
        "Deployment Schritte",
        [{"id": "1", "text": "Backup", "checked": True}],
        message_id=555,
    )
    assert edit_cl["method"] == "editMessageChecklist"
    assert edit_cl["message_id"] == 555

    media = build_media_caption_payload(
        -100123,
        "https://example.org/cam.jpg",
        caption="Hofkamera",
        show_caption_above_media=True,
    )
    assert media["method"] == "sendPhoto"
    assert media["show_caption_above_media"] is True

    fb_row = build_feedback_row("security")
    assert [b["callback_data"] for b in fb_row] == [
        "fb:up:security",
        "fb:snooze_2h:security",
        "fb:less:security",
    ]
    ap_btns = build_autopilot_buttons(action_id="a1", pattern_id="night_lights")
    assert [b["callback_data"] for b in ap_btns] == [
        "autopilot:undo:a1",
        "autopilot:block:night_lights",
    ]
    kb = build_inline_keyboard(
        [],
        feedback_category="climate",
        autopilot_undo_id="u9",
        autopilot_block_pattern="eco_heat",
    )
    assert len(kb["inline_keyboard"]) == 2
    assert kb["inline_keyboard"][0][0]["callback_data"] == "autopilot:undo:u9"
    assert kb["inline_keyboard"][1][0]["callback_data"] == "fb:up:climate"

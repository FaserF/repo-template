"""Unit tests for faserf_ai_core.notify and faserf_ai_core.autopilot."""

from __future__ import annotations

import asyncio
from typing import Any

import pytest
from faserf_ai_core import (
    AutopilotConfig,
    AutopilotDomain,
    AutopilotMode,
    ChecklistItemSpec,
    CopyButtonSpec,
    LiveCardSpec,
    NotificationEnvelope,
    NotifyActionSpec,
    PresenceAttentionState,
    evaluate_autopilot_guardrails,
    select_delivery_plan,
    send_emergency_telegram_fallback,
    serialize_for_companion,
    serialize_for_launcher,
    serialize_for_ntfy,
    serialize_for_telegram,
    serialize_for_webpush,
    should_deliver_silently,
    strip_markdown_for_speech,
)


def test_strip_markdown_for_speech_and_envelope_roundtrip() -> None:
    raw = (
        "Bitte prüfen Sie **Knoten A** unter [Dashboard](https://example.org/x) "
        "`docker ps` ```bash\necho secret\n``` <blockquote expandable>Log</blockquote>"
    )
    spoken = strip_markdown_for_speech(raw)
    assert "Bitte prüfe Knoten A unter Dashboard docker ps Log" == spoken
    assert "https://" not in spoken
    assert "**" not in spoken

    env = NotificationEnvelope(
        id="env-1",
        idempotency_key="idem-1",
        topic="infra",
        category="container_health",
        triage_tier="urgent",
        title="Bitte prüfen Sie Container",
        message="**Gateway** antwortet nicht.",
        tag="gw:down",
        replace_tag="gw:down",
        occurrence_count=2,
        expandable_details="exit code 137",
        checklist_items=(ChecklistItemSpec(id="1", text="Logs prüfen", checked=True),),
        actions=(NotifyActionSpec(id="restart_gw", label="Neu starten"),),
        copy_buttons=(CopyButtonSpec(label="Befehl", copy_text="docker restart gw"),),
        media_url="https://example.org/snap.jpg",
        show_caption_above_media=True,
        effect="fire",
        tts_policy="urgent_only",
    )
    reloaded = NotificationEnvelope.from_dict(env.to_dict())
    assert reloaded.id == "env-1"
    assert reloaded.actions[0].id == "restart_gw"
    assert reloaded.checklist_items[0].checked is True

    tg = serialize_for_telegram(env, include_feedback=True)
    assert tg["topic"] == "infra"
    assert tg["show_caption_above_media"] is True
    assert tg["message_effect_id"] == "5104841245755180586"
    assert "×2" in tg["text"]
    assert "Bitte prüfe Container" in tg["text"]
    kb_rows = tg["reply_markup"]["inline_keyboard"]
    assert kb_rows[0][0]["callback_data"] == "restart_gw"
    assert kb_rows[1][0]["copy_text"] == {"text": "docker restart gw"}
    assert [b["callback_data"] for b in kb_rows[2]] == [
        "fb:up:container_health",
        "fb:snooze_2h:container_health",
        "fb:less:container_health",
    ]

    comp_silent = serialize_for_companion(env, silent_override=True)
    assert comp_silent["data"]["channel"] == "faserf_infra_silent"
    assert comp_silent["data"]["importance"] == "low"
    assert comp_silent["data"]["push"]["interruption-level"] == "passive"

    comp_loud = serialize_for_companion(env, silent_override=False)
    assert comp_loud["data"]["channel"] == "faserf_infra_urgent"
    assert comp_loud["data"]["importance"] == "high"
    assert comp_loud["data"]["ttl"] == 0

    launcher = serialize_for_launcher(env)
    assert launcher["type"] == "faserf.notification"
    assert "Gateway antwortet nicht." in launcher["speech_text"]

    wp = serialize_for_webpush(env)
    assert wp["requireInteraction"] is True
    assert wp["actions"] == [{"action": "restart_gw", "title": "Neu starten"}]

    ntfy = serialize_for_ntfy(env, ntfy_topic="ops-wake")
    assert ntfy["priority"] == 5
    assert ntfy["topic"] == "ops-wake"


def test_attention_first_routing_and_smart_silent_policy() -> None:
    now = 1_700_000_000.0
    desktop = PresenceAttentionState.from_dict(
        {
            "device_id": "desk-1",
            "platform": "desktop",
            "foreground": True,
            "screen_on": True,
            "input_focused": True,
            "speaker_entity": "media_player.office_speaker",
            "last_active_ts": now - 5,
        }
    )
    phone = PresenceAttentionState(
        device_id="phone-1",
        platform="android_mobile",
        foreground=False,
        screen_on=False,
        last_active_ts=now - 600,
    )

    urgent_env = NotificationEnvelope(
        id="u-1",
        topic="infra",
        triage_tier="urgent",
        message="Node unreachable",
        tts_policy="urgent_only",
    )
    plan = select_delivery_plan(urgent_env, [phone, desktop], now_ts=now)
    assert plan.active_hud_device_id == "desk-1"
    by_surface = {s.surface: s for s in plan.primary_surfaces}
    assert by_surface["launcher_hud"].device_id == "desk-1"
    assert by_surface["launcher_hud"].silent is False
    # Active HUD targeted -> Telegram mirror MUST be silent
    assert by_surface["telegram"].role == "mirror"
    assert by_surface["telegram"].silent is True
    assert plan.tts_entity == "media_player.office_speaker"
    # 90s unacknowledged escalation planned
    assert plan.escalation is not None
    assert plan.escalation.delay_s == 90
    esc_surfaces = {s.surface for s in plan.escalation.surfaces}
    assert {"companion_push", "telegram", "ntfy", "tts"} <= esc_surfaces

    # Intermediate Live-Card progress updates are always silent & do not escalate
    progress_env = NotificationEnvelope(
        id="p-1",
        topic="code",
        triage_tier="urgent",
        message="Build 60%",
        live_card=LiveCardSpec(scope="ci:42", is_intermediate=True),
    )
    assert (
        should_deliver_silently(progress_env, [desktop], surface="launcher_hud") is True
    )
    prog_plan = select_delivery_plan(progress_env, [desktop], now_ts=now)
    assert all(s.silent is True for s in prog_plan.primary_surfaces)
    assert prog_plan.escalation is None

    # Digest tier routes solely to silent Telegram archive
    digest_env = NotificationEnvelope(id="d-1", triage_tier="digest", message="Summary")
    digest_plan = select_delivery_plan(digest_env, [desktop], now_ts=now)
    assert len(digest_plan.primary_surfaces) == 1
    assert digest_plan.primary_surfaces[0].surface == "telegram"
    assert digest_plan.primary_surfaces[0].silent is True

    # Normal tier during quiet_hours / sleep / in_call / work_focus -> silent
    normal_env = NotificationEnvelope(
        id="n-1", triage_tier="normal", message="Package arrived"
    )
    for flag in ("quiet_hours", "sleeping", "in_call", "work_focus"):
        st = PresenceAttentionState(
            device_id="p", platform="android_mobile", **{flag: True}
        )
        assert should_deliver_silently(normal_env, st, surface="telegram") is True
        assert should_deliver_silently(urgent_env, st, surface="telegram") is False


def test_emergency_telegram_fallback_guard_and_reconcile_metadata() -> None:
    with pytest.raises(RuntimeError, match="outage"):
        asyncio.run(
            send_emergency_telegram_fallback(
                bot_token="123:SECRET_TOKEN",
                chat_id=-100999,
                text="Alert",
                aegisbot_healthy=True,
            )
        )

    captured: list[tuple[str, dict[str, Any]]] = []

    async def _ok_transport(
        url: str, payload: dict[str, Any], _t: float
    ) -> dict[str, Any]:
        captured.append((url, payload))
        return {"ok": True, "result": {"message_id": 881}}

    res = asyncio.run(
        send_emergency_telegram_fallback(
            bot_token="123:SECRET_TOKEN",
            chat_id=-100999,
            thread_id=12,
            text="AegisBot down",
            idempotency_key="emerg-k1",
            tag="aegis:down",
            transport=_ok_transport,
        )
    )
    assert res.ok is True
    assert res.message_id == 881
    assert res.reconcile_metadata["reconcile_silent"] is True
    assert res.reconcile_metadata["telegram_message_id"] == 881
    assert captured[0][1]["message_thread_id"] == 12

    async def _boom_transport(_u: str, _p: dict[str, Any], _t: float) -> dict[str, Any]:
        raise OSError(
            "failed connecting to https://api.telegram.org/bot123:SECRET_TOKEN/sendMessage"
        )

    err_res = asyncio.run(
        send_emergency_telegram_fallback(
            bot_token="123:SECRET_TOKEN",
            chat_id=-100999,
            text="AegisBot down",
            transport=_boom_transport,
        )
    )
    assert err_res.ok is False
    assert err_res.error is not None
    assert "SECRET_TOKEN" not in err_res.error


def test_autopilot_modes_and_hard_vetoes() -> None:
    cfg = AutopilotConfig(
        default_mode=AutopilotMode.COMFORT_AUTOPILOT,
        domain_modes={AutopilotDomain.INFRA_HEALING: AutopilotMode.FULL_AUTONOMOUS},
        cooldown_minutes=30,
    )

    # Approved comfort autopilot generates undo & block callbacks
    ok = evaluate_autopilot_guardrails(
        AutopilotDomain.LIGHTING,
        cfg,
        action_id="act-42",
        pattern_id="evening_dim",
    )
    assert ok.allowed is True
    assert ok.vetoed is False
    assert ok.undo_callback == "autopilot:undo:act-42"
    assert ok.block_callback == "autopilot:block:evening_dim"
    assert len(ok.inline_actions) == 2

    # Appliances/PV in comfort_autopilot downgrades to suggestion
    pv = evaluate_autopilot_guardrails(
        AutopilotDomain.APPLIANCES_PV, cfg, action_id="pv-1"
    )
    assert pv.allowed is False
    assert pv.should_suggest is True

    # Every hard-veto blocks even FULL_AUTONOMOUS
    for kwargs, expected_reason in (
        ({"guest_mode": True}, "guest_mode"),
        ({"sleep_mode": True}, "sleep_mode"),
        (
            {"manual_override_active": True, "minutes_since_manual_override": 12},
            "manual_override_active",
        ),
        ({"gated_host": True}, "gated_host"),
        ({"target_host": "gaming-pc"}, "gated_host"),
        ({"critical_power_cut": True}, "critical_power_cut"),
        ({"external_third_party_recipient": True}, "external_third_party_recipient"),
    ):
        vetoed = evaluate_autopilot_guardrails(
            AutopilotDomain.INFRA_HEALING, cfg, action_id="heal-1", **kwargs
        )
        assert vetoed.allowed is False
        assert vetoed.vetoed is True
        assert vetoed.reason == expected_reason

    # Manual override older than cooldown_minutes is no longer vetoed
    expired = evaluate_autopilot_guardrails(
        AutopilotDomain.LIGHTING,
        cfg,
        manual_override_active=True,
        minutes_since_manual_override=45,
    )
    assert expired.allowed is True
    assert expired.vetoed is False

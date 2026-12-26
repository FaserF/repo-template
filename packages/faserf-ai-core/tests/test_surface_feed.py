"""Unit tests for unified ambient surface feed projection and living-room privacy."""

from __future__ import annotations

from faserf_ai_core.notify import (
    MAX_STATUS_PILLS,
    NotificationEnvelope,
    project_ambient_surface_feed,
    redact_notice_for_shared_screen,
)


def test_envelope_camera_and_privacy_fields_validate() -> None:
    env = NotificationEnvelope(
        id="door-1",
        topic="smarthome",
        triage_tier="urgent",
        title="Doorbell",
        message="Motion at front door",
        camera_entity_id="camera.front_door",
        snapshot_url="/api/camera_proxy/camera.front_door",
        privacy_redacted_summary="Doorbell ring",
        source_surface="ha",
        expires_at_ms=2_000_000_000_000,
    )
    errors = env.validate()
    assert errors == []
    restored = NotificationEnvelope.from_dict(env.to_dict())
    assert restored.camera_entity_id == "camera.front_door"
    assert restored.snapshot_url == "/api/camera_proxy/camera.front_door"
    assert restored.expires_at_ms == 2_000_000_000_000


def test_living_room_chat_privacy_redaction() -> None:
    raw = {
        "id": "msg-1",
        "topic": "comms",
        "category": "chat",
        "title": "Alice",
        "message": "Super secret dinner code 1234",
        "occurrence_count": 3,
    }
    red = redact_notice_for_shared_screen(raw, living_room_privacy=True)
    assert red["redacted"] is True
    assert "1234" not in red["message"]
    assert "3 new messages" in red["message"]

    open_msg = redact_notice_for_shared_screen(raw, living_room_privacy=False)
    assert open_msg["message"] == "Super secret dinner code 1234"


def test_adaptive_one_to_two_spotlight_and_devops_filtering() -> None:
    now_ms = 1_800_000_000_000
    calm_stage = project_ambient_surface_feed(
        insights=[
            {"id": "b1", "category": "AI BRIEFING", "title": "Good morning", "subtitle": "Sunny day"},
            {"id": "n1", "category": "NEWS", "title": "Tech headline", "subtitle": "Source", "created_at_ms": now_ms - 1000},
            {"id": "f1", "category": "FLEET", "title": "26/26 containers healthy", "triage_tier": "normal"},
        ],
        status_pills=["⚡ 240 W", "💡 2 lights", "📅 Standup 10:00", "Extra pill"],
        fleet_pill="🤖 2 agents active",
        now_ms=now_ms,
        local_hour=10,
    )
    assert calm_stage["primary_card"] is not None
    assert calm_stage["secondary_card"] is None
    assert calm_stage["has_pinned_alert"] is False
    assert len(calm_stage["status_pills"]) == MAX_STATUS_PILLS
    assert all("containers healthy" not in it["title"] for it in calm_stage["items"])

    alert_stage = project_ambient_surface_feed(
        notices=[
            {"id": "d1", "topic": "smarthome", "triage_tier": "urgent", "title": "Front door", "message": "Visitor", "camera_entity_id": "camera.front"},
        ],
        appliances=[
            {"id": "w1", "name": "Washer", "state_label": "Running", "progress_percent": 65, "eta_label": "18m"},
        ],
        insights=[
            {"id": "n1", "category": "NEWS", "title": "News item", "subtitle": "Sub"},
        ],
        excluded_titles=["Excluded Title"],
        now_ms=now_ms,
        local_hour=8,
    )
    assert alert_stage["has_pinned_alert"] is True
    assert alert_stage["primary_card"]["kind"] == "camera_alert"
    assert alert_stage["primary_card"]["dwell_multiplier"] == 2.0
    assert alert_stage["secondary_card"] is not None

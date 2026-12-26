"""Multi-surface notification envelope, Attention-First routing, and emergency fallback."""

from __future__ import annotations

from .emergency_telegram import (
    EmergencyTelegramResult,
    send_emergency_telegram_fallback,
)
from .envelope import (
    FALLBACK_POLICIES,
    PARSE_MODES,
    TARGET_SURFACES,
    TRIAGE_TIERS,
    TTS_POLICIES,
    ChecklistItemSpec,
    LiveCardSpec,
    NotificationEnvelope,
    NotifyActionSpec,
    serialize_for_companion,
    serialize_for_launcher,
    serialize_for_ntfy,
    serialize_for_telegram,
    serialize_for_webpush,
    strip_markdown_for_speech,
    validate_envelope_dict,
)
from .routing import (
    DeliveryPlan,
    EscalationStep,
    PresenceAttentionState,
    SurfaceTarget,
    plan_unacknowledged_escalation,
    select_delivery_plan,
    should_deliver_silently,
)
from .surface_feed import (
    MAX_STATUS_PILLS,
    project_ambient_surface_feed,
    redact_notice_for_shared_screen,
)

__all__ = [
    "FALLBACK_POLICIES",
    "MAX_STATUS_PILLS",
    "PARSE_MODES",
    "TARGET_SURFACES",
    "TRIAGE_TIERS",
    "TTS_POLICIES",
    "ChecklistItemSpec",
    "DeliveryPlan",
    "EmergencyTelegramResult",
    "EscalationStep",
    "LiveCardSpec",
    "NotificationEnvelope",
    "NotifyActionSpec",
    "PresenceAttentionState",
    "SurfaceTarget",
    "plan_unacknowledged_escalation",
    "project_ambient_surface_feed",
    "redact_notice_for_shared_screen",
    "select_delivery_plan",
    "send_emergency_telegram_fallback",
    "serialize_for_companion",
    "serialize_for_launcher",
    "serialize_for_ntfy",
    "serialize_for_telegram",
    "serialize_for_webpush",
    "should_deliver_silently",
    "strip_markdown_for_speech",
    "validate_envelope_dict",
]

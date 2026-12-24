"""Attention-First multi-surface notification routing matrix and Smart Silent policy."""

from __future__ import annotations

from collections.abc import Mapping, Sequence
from dataclasses import asdict, dataclass
from datetime import datetime
from typing import Any

from .envelope import NotificationEnvelope

_PLATFORM_PRIORITY: dict[str, int] = {
    "desktop": 50,
    "web_pwa": 45,
    "android_tablet": 40,
    "android_mobile": 35,
    "ios": 35,
    "android_tv": 25,
    "smart_speaker": 10,
    "unknown": 0,
}


def _parse_timestamp(raw: Any) -> float:
    if isinstance(raw, int | float) and not isinstance(raw, bool):
        return float(raw)
    if isinstance(raw, str) and raw.strip():
        cleaned = raw.strip()
        try:
            return float(cleaned)
        except ValueError:
            return datetime.fromisoformat(cleaned.replace("Z", "+00:00")).timestamp()
    return 0.0


@dataclass(frozen=True, slots=True)
class PresenceAttentionState:
    """Canonical per-device attention & presence state matching wire JSON schema."""

    device_id: str
    platform: str = "unknown"
    foreground: bool = False
    screen_on: bool = False
    input_focused: bool = False
    media_playing: bool = False
    in_call: bool = False
    work_focus: bool = False
    sleeping: bool = False
    quiet_hours: bool = False
    area_id: str | None = None
    speaker_entity: str | None = None
    last_active_ts: float = 0.0

    @classmethod
    def from_dict(cls, data: Mapping[str, Any]) -> PresenceAttentionState:
        return cls(
            device_id=str(data["device_id"]),
            platform=str(data.get("platform") or "unknown"),
            foreground=bool(data.get("foreground", False)),
            screen_on=bool(data.get("screen_on", False)),
            input_focused=bool(data.get("input_focused", False)),
            media_playing=bool(data.get("media_playing", False)),
            in_call=bool(data.get("in_call", False)),
            work_focus=bool(data.get("work_focus", False)),
            sleeping=bool(data.get("sleeping", False)),
            quiet_hours=bool(data.get("quiet_hours", False)),
            area_id=str(data["area_id"]) if data.get("area_id") else None,
            speaker_entity=str(data["speaker_entity"])
            if data.get("speaker_entity")
            else None,
            last_active_ts=_parse_timestamp(data.get("last_active_ts", 0.0)),
        )

    def to_dict(self) -> dict[str, Any]:
        return asdict(self)


@dataclass(frozen=True, slots=True)
class SurfaceTarget:
    """Concrete surface delivery instruction within a ``DeliveryPlan``."""

    surface: str
    device_id: str | None = None
    silent: bool = False
    role: str = "primary"


@dataclass(frozen=True, slots=True)
class EscalationStep:
    """Delayed escalation triggered if an urgent alert remains unacknowledged."""

    delay_s: int
    surfaces: tuple[SurfaceTarget, ...]
    require_unacknowledged: bool = True
    reason: str = "unacknowledged_timeout"


@dataclass(frozen=True, slots=True)
class DeliveryPlan:
    """Deterministic multi-surface delivery plan produced by Attention-First routing."""

    envelope_id: str
    triage_tier: str
    primary_surfaces: tuple[SurfaceTarget, ...]
    active_hud_device_id: str | None
    escalation: EscalationStep | None
    tts_entity: str | None = None


def should_deliver_silently(
    envelope: NotificationEnvelope,
    attention: PresenceAttentionState | Sequence[PresenceAttentionState] | None = None,
    *,
    surface: str = "telegram",
    active_hud_targeted: bool = False,
    is_intermediate_update: bool = False,
) -> bool:
    """Evaluate Smart Silent Policy for a target surface."""
    tier = envelope.normalized_tier()
    if is_intermediate_update or (
        envelope.live_card is not None and envelope.live_card.is_intermediate
    ):
        return True
    if tier == "digest" or (active_hud_targeted and surface == "telegram"):
        return True
    if tier == "urgent":
        return False
    if envelope.silent:
        return True
    states = (
        ()
        if attention is None
        else (
            (attention,)
            if isinstance(attention, PresenceAttentionState)
            else tuple(attention)
        )
    )
    return any(s.quiet_hours or s.sleeping or s.in_call or s.work_focus for s in states)


def _select_active_hud(
    states: Sequence[PresenceAttentionState],
    *,
    now_ts: float | None,
    active_window_s: float,
) -> PresenceAttentionState | None:
    candidates = [
        s
        for s in states
        if s.screen_on
        and not s.sleeping
        and (
            s.input_focused
            or s.foreground
            or (
                now_ts is not None
                and s.last_active_ts > 0
                and (now_ts - s.last_active_ts) <= active_window_s
            )
        )
    ]
    if not candidates:
        return None
    return max(
        candidates,
        key=lambda s: (
            int(s.input_focused),
            int(s.foreground),
            int(not s.media_playing),
            _PLATFORM_PRIORITY.get(s.platform, 0),
            s.last_active_ts,
            s.device_id,
        ),
    )


def plan_unacknowledged_escalation(
    envelope: NotificationEnvelope,
    states: Sequence[PresenceAttentionState] = (),
    *,
    default_delay_s: int = 90,
) -> EscalationStep | None:
    """Build 90s unacknowledged escalation step for urgent notifications."""
    tier = envelope.normalized_tier()
    delay = (
        envelope.escalate_after_s
        if envelope.escalate_after_s is not None
        else (default_delay_s if tier == "urgent" else None)
    )
    if delay is None or delay <= 0:
        return None
    targets = [
        SurfaceTarget("companion_push", silent=False, role="escalation"),
        SurfaceTarget("telegram", silent=False, role="escalation"),
        SurfaceTarget("ntfy", silent=False, role="escalation"),
    ]
    speaker = next(
        (s.speaker_entity for s in states if s.speaker_entity and not s.in_call), None
    )
    if speaker and envelope.tts_policy != "never":
        targets.append(
            SurfaceTarget("tts", device_id=speaker, silent=False, role="escalation")
        )
    return EscalationStep(delay_s=int(delay), surfaces=tuple(targets))


def select_delivery_plan(
    envelope: NotificationEnvelope,
    states: Sequence[PresenceAttentionState] = (),
    *,
    now_ts: float | None = None,
    active_window_s: float = 120.0,
    default_escalate_s: int = 90,
) -> DeliveryPlan:
    """Compute deterministic Attention-First multi-surface delivery plan."""
    tier = envelope.normalized_tier()
    allowed = set(envelope.target_surfaces)
    is_inter = envelope.live_card is not None and envelope.live_card.is_intermediate
    if tier == "digest":
        return DeliveryPlan(
            envelope.id,
            tier,
            (SurfaceTarget("telegram", silent=True, role="digest_store"),),
            None,
            None,
        )

    active_hud = _select_active_hud(
        states, now_ts=now_ts, active_window_s=active_window_s
    )
    hud_targeted = active_hud is not None and (not allowed or "launcher_hud" in allowed)
    surfaces: list[SurfaceTarget] = []
    if hud_targeted and active_hud is not None:
        surfaces.append(
            SurfaceTarget(
                "launcher_hud",
                device_id=active_hud.device_id,
                silent=should_deliver_silently(
                    envelope,
                    states,
                    surface="launcher_hud",
                    active_hud_targeted=True,
                    is_intermediate_update=is_inter,
                ),
            )
        )
        if not allowed or "telegram" in allowed:
            surfaces.append(SurfaceTarget("telegram", silent=True, role="mirror"))
    else:
        tg_silent = should_deliver_silently(
            envelope,
            states,
            surface="telegram",
            active_hud_targeted=False,
            is_intermediate_update=is_inter,
        )
        if not allowed or "telegram" in allowed:
            surfaces.append(SurfaceTarget("telegram", silent=tg_silent, role="primary"))
        has_mobile = any(s.platform in {"android_mobile", "ios"} for s in states)
        if (tier == "urgent" or has_mobile) and (
            not allowed or "companion_push" in allowed
        ):
            surfaces.append(
                SurfaceTarget("companion_push", silent=tg_silent, role="primary")
            )

    tts_entity: str | None = None
    can_speak = envelope.tts_policy == "always" or (
        tier == "urgent"
        and envelope.tts_policy in {"urgent_only", "attention_aware"}
        and not any(s.in_call or s.sleeping for s in states)
    )
    if can_speak and (not allowed or "tts" in allowed):
        src = (
            active_hud
            if (active_hud and active_hud.speaker_entity)
            else next((s for s in states if s.speaker_entity), None)
        )
        if src and src.speaker_entity:
            tts_entity = src.speaker_entity
            surfaces.append(SurfaceTarget("tts", device_id=tts_entity, silent=False))

    escalation = (
        None
        if is_inter
        else plan_unacknowledged_escalation(
            envelope, states, default_delay_s=default_escalate_s
        )
    )
    return DeliveryPlan(
        envelope_id=envelope.id,
        triage_tier=tier,
        primary_surfaces=tuple(surfaces),
        active_hud_device_id=active_hud.device_id
        if hud_targeted and active_hud
        else None,
        escalation=escalation,
        tts_entity=tts_entity,
    )

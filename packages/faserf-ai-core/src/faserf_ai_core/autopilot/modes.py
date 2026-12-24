"""Domain autopilot modes, configuration, and deterministic safety guardrails."""

from __future__ import annotations

from collections.abc import Mapping
from dataclasses import dataclass, field
from enum import StrEnum

from ..telegram.bot_api9 import ActionButtonSpec


class AutopilotMode(StrEnum):
    """Progressive autonomy tiers for SmartHome and fleet domains."""

    OFF = "off"
    LEARN_ONLY = "learn_only"
    SUGGEST = "suggest"
    COMFORT_AUTOPILOT = "comfort_autopilot"
    FULL_AUTONOMOUS = "full_autonomous"


class AutopilotDomain(StrEnum):
    """Governed operational domains eligible for autopilot policies."""

    LIGHTING = "lighting"
    CLIMATE = "climate"
    APPLIANCES_PV = "appliances_pv"
    MEDIA_HANDOFF = "media_handoff"
    NOTIFICATIONS = "notifications"
    INFRA_HEALING = "infra_healing"


_COMFORT_DOMAINS: frozenset[AutopilotDomain] = frozenset(
    {
        AutopilotDomain.LIGHTING,
        AutopilotDomain.CLIMATE,
        AutopilotDomain.MEDIA_HANDOFF,
        AutopilotDomain.NOTIFICATIONS,
    }
)


def _normalize_enum[E: StrEnum](value: E | str, enum_cls: type[E]) -> E:
    return value if isinstance(value, enum_cls) else enum_cls(value.strip().lower())


@dataclass(frozen=True, slots=True)
class AutopilotConfig:
    """Autopilot policy configuration across SmartHome & fleet domains."""

    default_mode: AutopilotMode = AutopilotMode.SUGGEST
    domain_modes: Mapping[AutopilotDomain | str, AutopilotMode | str] = field(
        default_factory=dict
    )
    cooldown_minutes: int = 30
    gated_hosts: frozenset[str] = field(
        default_factory=lambda: frozenset({"gaming-pc", "gaming_pc", "workstation-gpu"})
    )

    def mode_for_domain(self, domain: AutopilotDomain | str) -> AutopilotMode:
        """Resolve effective ``AutopilotMode`` for ``domain``."""
        norm_domain = _normalize_enum(domain, AutopilotDomain)
        for key, raw_mode in self.domain_modes.items():
            if _normalize_enum(key, AutopilotDomain) == norm_domain:
                return _normalize_enum(raw_mode, AutopilotMode)
        return _normalize_enum(self.default_mode, AutopilotMode)


@dataclass(frozen=True, slots=True)
class AutopilotDecision:
    """Outcome of evaluating an autopilot candidate action against hard-vetoes."""

    domain: AutopilotDomain
    mode: AutopilotMode
    allowed: bool
    should_suggest: bool
    should_record_learning: bool
    vetoed: bool
    reason: str
    undo_callback: str | None = None
    block_callback: str | None = None
    inline_actions: tuple[ActionButtonSpec, ...] = ()


def _build_inline_controls(
    action_id: str | None, pattern_id: str | None
) -> tuple[str | None, str | None, tuple[ActionButtonSpec, ...]]:
    undo_cb: str | None = None
    block_cb: str | None = None
    buttons: list[ActionButtonSpec] = []
    if action_id and action_id.strip():
        undo_cb = f"autopilot:undo:{action_id.strip().replace(' ', '_')}"[:64]
        buttons.append(ActionButtonSpec("↩️ Rückgängig", callback_data=undo_cb))
    if pattern_id and pattern_id.strip():
        block_cb = f"autopilot:block:{pattern_id.strip().replace(' ', '_')}"[:64]
        buttons.append(ActionButtonSpec("🚫 Muster blockieren", callback_data=block_cb))
    return undo_cb, block_cb, tuple(buttons)


def evaluate_autopilot_guardrails(
    domain: AutopilotDomain | str,
    config: AutopilotConfig | None = None,
    *,
    mode: AutopilotMode | str | None = None,
    action_id: str | None = None,
    pattern_id: str | None = None,
    guest_mode: bool = False,
    sleep_mode: bool = False,
    manual_override_active: bool = False,
    minutes_since_manual_override: float | None = None,
    gated_host: bool = False,
    target_host: str | None = None,
    critical_power_cut: bool = False,
    external_third_party_recipient: bool = False,
    is_high_impact: bool = False,
) -> AutopilotDecision:
    """Evaluate autopilot hard-vetoes and produce inline undo/block actions."""
    cfg = config or AutopilotConfig()
    norm_domain = _normalize_enum(domain, AutopilotDomain)
    eff_mode = (
        _normalize_enum(mode, AutopilotMode)
        if mode is not None
        else cfg.mode_for_domain(norm_domain)
    )
    norm_host = (target_host or "").strip().lower()
    is_host_gated = gated_host or (
        bool(norm_host) and norm_host in {h.lower() for h in cfg.gated_hosts}
    )
    in_cooldown = (
        manual_override_active
        and (
            minutes_since_manual_override is None
            or minutes_since_manual_override < cfg.cooldown_minutes
        )
    ) or (
        minutes_since_manual_override is not None
        and minutes_since_manual_override < cfg.cooldown_minutes
    )

    for triggered, veto_reason in (
        (critical_power_cut, "critical_power_cut"),
        (external_third_party_recipient, "external_third_party_recipient"),
        (is_host_gated, "gated_host"),
        (guest_mode, "guest_mode"),
        (sleep_mode, "sleep_mode"),
        (in_cooldown, "manual_override_active"),
    ):
        if triggered:
            return AutopilotDecision(
                norm_domain,
                eff_mode,
                False,
                False,
                eff_mode != AutopilotMode.OFF,
                True,
                veto_reason,
            )

    if eff_mode in {AutopilotMode.OFF, AutopilotMode.LEARN_ONLY}:
        is_learn = eff_mode == AutopilotMode.LEARN_ONLY
        return AutopilotDecision(
            norm_domain,
            eff_mode,
            False,
            False,
            is_learn,
            False,
            "learn_only" if is_learn else "mode_off",
        )

    undo_cb, block_cb, buttons = _build_inline_controls(
        action_id, pattern_id or (norm_domain.value if action_id else None)
    )
    if eff_mode == AutopilotMode.SUGGEST or (
        eff_mode == AutopilotMode.COMFORT_AUTOPILOT
        and (norm_domain not in _COMFORT_DOMAINS or is_high_impact)
    ):
        reason = (
            "suggest_confirmation_required"
            if eff_mode == AutopilotMode.SUGGEST
            else "comfort_autopilot_domain_requires_confirmation"
        )
        return AutopilotDecision(
            norm_domain,
            eff_mode,
            False,
            True,
            True,
            False,
            reason,
            undo_cb,
            block_cb,
            buttons,
        )

    return AutopilotDecision(
        norm_domain,
        eff_mode,
        True,
        False,
        True,
        False,
        f"{eff_mode.value}_approved",
        undo_cb,
        block_cb,
        buttons,
    )


__all__ = [
    "AutopilotConfig",
    "AutopilotDecision",
    "AutopilotDomain",
    "AutopilotMode",
    "evaluate_autopilot_guardrails",
]

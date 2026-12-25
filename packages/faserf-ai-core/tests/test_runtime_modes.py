"""Unit tests for faserf_ai_core.runtime_modes."""

from __future__ import annotations

import faserf_ai_core
import pytest
from faserf_ai_core import (
    TELEGRAM_DESTRUCTIVE_METHODS,
    TELEGRAM_READ_ONLY_METHODS,
    DryRunMentionPolicy,
    ModeDecision,
    OperationMode,
    OutboundActionDecision,
    SystemMode,
    evaluate_outbound_policy,
    is_destructive_method,
    is_read_only_method,
)


def test_package_version_and_exports() -> None:
    assert faserf_ai_core.__version__ == "11.1.0"
    for name in (
        "SystemMode",
        "OperationMode",
        "DryRunMentionPolicy",
        "OutboundActionDecision",
        "TELEGRAM_READ_ONLY_METHODS",
        "TELEGRAM_DESTRUCTIVE_METHODS",
        "ModeDecision",
        "is_read_only_method",
        "is_destructive_method",
        "evaluate_outbound_policy",
    ):
        assert name in faserf_ai_core.__all__


def test_enum_values() -> None:
    assert [(m.name, m.value) for m in SystemMode] == [
        ("LIVE", "live"),
        ("DEMO", "demo"),
        ("MAINTENANCE", "maintenance"),
    ]
    assert [(m.name, m.value) for m in OperationMode] == [
        ("LIVE", "live"),
        ("DRY_RUN", "dry_run"),
        ("LEARN", "learn"),
    ]
    assert [(m.name, m.value) for m in DryRunMentionPolicy] == [
        ("ADMINS_ONLY", "admins_only"),
        ("EVERYONE", "everyone"),
        ("OFF", "off"),
    ]
    assert [(m.name, m.value) for m in OutboundActionDecision] == [
        ("ALLOW", "allow"),
        ("INTERCEPT_DRY_RUN", "intercept_dry_run"),
        ("SUPPRESS_LEARN", "suppress_learn"),
        ("BLOCK_MAINTENANCE", "block_maintenance"),
    ]


def test_method_sets_and_helpers() -> None:
    assert TELEGRAM_READ_ONLY_METHODS.isdisjoint(TELEGRAM_DESTRUCTIVE_METHODS)
    assert len(TELEGRAM_READ_ONLY_METHODS) == 19
    assert len(TELEGRAM_DESTRUCTIVE_METHODS) == 23

    for method in TELEGRAM_READ_ONLY_METHODS:
        assert is_read_only_method(method) is True
        assert is_destructive_method(method) is False

    for method in TELEGRAM_DESTRUCTIVE_METHODS:
        assert is_destructive_method(method) is True
        assert is_read_only_method(method) is False

    assert is_read_only_method(" getme ") is True
    assert is_destructive_method(" DeleteMessage ") is True
    assert is_read_only_method("sendMessage") is False
    assert is_destructive_method("sendMessage") is False


@pytest.mark.parametrize(
    ("op_mode", "sys_mode"),
    [
        (OperationMode.LIVE, SystemMode.LIVE),
        (OperationMode.DRY_RUN, SystemMode.LIVE),
        (OperationMode.LEARN, SystemMode.LIVE),
        (OperationMode.LIVE, SystemMode.MAINTENANCE),
        (OperationMode.DRY_RUN, SystemMode.DEMO),
    ],
)
def test_read_only_always_allowed(op_mode: OperationMode, sys_mode: SystemMode) -> None:
    result = evaluate_outbound_policy(
        "getChat",
        operation_mode=op_mode,
        system_mode=sys_mode,
        mention_policy=DryRunMentionPolicy.OFF,
    )
    assert result == ModeDecision(
        decision=OutboundActionDecision.ALLOW,
        reason="read_only_method",
        is_destructive=False,
        is_read_only=True,
        mention_bypass_used=False,
    )


def test_maintenance_blocks_non_read_only() -> None:
    result = evaluate_outbound_policy(
        "sendMessage",
        operation_mode=OperationMode.LIVE,
        system_mode=SystemMode.MAINTENANCE,
        mention_policy=DryRunMentionPolicy.EVERYONE,
        is_explicit_mention=True,
        is_sender_admin=True,
    )
    assert result == ModeDecision(
        decision=OutboundActionDecision.BLOCK_MAINTENANCE,
        reason="system_maintenance",
        is_destructive=False,
        is_read_only=False,
    )


def test_learn_suppresses_non_read_only() -> None:
    result = evaluate_outbound_policy(
        "banChatMember",
        operation_mode="LEARN",
        system_mode="demo",
        mention_policy="EVERYONE",
        is_explicit_mention=True,
        is_sender_admin=True,
    )
    assert result == ModeDecision(
        decision=OutboundActionDecision.SUPPRESS_LEARN,
        reason="learn_mode_read_only",
        is_destructive=True,
        is_read_only=False,
    )


@pytest.mark.parametrize("policy", list(DryRunMentionPolicy))
def test_dry_run_always_blocks_destructive(policy: DryRunMentionPolicy) -> None:
    result = evaluate_outbound_policy(
        "banChatMember",
        operation_mode=OperationMode.DRY_RUN,
        system_mode=SystemMode.LIVE,
        mention_policy=policy,
        is_explicit_mention=True,
        is_sender_admin=True,
    )
    assert result == ModeDecision(
        decision=OutboundActionDecision.INTERCEPT_DRY_RUN,
        reason="dry_run_destructive_blocked",
        is_destructive=True,
        is_read_only=False,
        mention_bypass_used=False,
    )


@pytest.mark.parametrize(
    (
        "policy",
        "is_mention",
        "is_admin",
        "expected_decision",
        "expected_reason",
        "bypass",
    ),
    [
        (
            DryRunMentionPolicy.EVERYONE,
            True,
            False,
            OutboundActionDecision.ALLOW,
            "dry_run_mention_escape_hatch",
            True,
        ),
        (
            DryRunMentionPolicy.ADMINS_ONLY,
            True,
            True,
            OutboundActionDecision.ALLOW,
            "dry_run_mention_escape_hatch",
            True,
        ),
        (
            DryRunMentionPolicy.ADMINS_ONLY,
            True,
            False,
            OutboundActionDecision.INTERCEPT_DRY_RUN,
            "dry_run_intercepted",
            False,
        ),
        (
            DryRunMentionPolicy.OFF,
            True,
            True,
            OutboundActionDecision.INTERCEPT_DRY_RUN,
            "dry_run_intercepted",
            False,
        ),
        (
            DryRunMentionPolicy.EVERYONE,
            False,
            True,
            OutboundActionDecision.INTERCEPT_DRY_RUN,
            "dry_run_intercepted",
            False,
        ),
    ],
)
def test_dry_run_mention_escape_hatch(
    policy: DryRunMentionPolicy,
    is_mention: bool,
    is_admin: bool,
    expected_decision: OutboundActionDecision,
    expected_reason: str,
    bypass: bool,
) -> None:
    result = evaluate_outbound_policy(
        "sendMessage",
        operation_mode=OperationMode.DRY_RUN,
        mention_policy=policy,
        is_explicit_mention=is_mention,
        is_sender_admin=is_admin,
    )
    assert result == ModeDecision(
        decision=expected_decision,
        reason=expected_reason,
        is_destructive=False,
        is_read_only=False,
        mention_bypass_used=bypass,
    )


def test_live_mode_allows_write_and_destructive() -> None:
    write_result = evaluate_outbound_policy("sendMessage", operation_mode="live")
    assert write_result == ModeDecision(
        decision=OutboundActionDecision.ALLOW,
        reason="live_mode",
        is_destructive=False,
        is_read_only=False,
    )

    destructive_result = evaluate_outbound_policy(
        "deleteMessage",
        operation_mode="live",
        system_mode="demo",
    )
    assert destructive_result == ModeDecision(
        decision=OutboundActionDecision.ALLOW,
        reason="live_mode",
        is_destructive=True,
        is_read_only=False,
    )


def test_invalid_enum_strings_raise_value_error() -> None:
    with pytest.raises(ValueError):
        evaluate_outbound_policy("sendMessage", operation_mode="invalid")
    with pytest.raises(ValueError):
        evaluate_outbound_policy(
            "sendMessage", operation_mode="live", system_mode="bad"
        )
    with pytest.raises(ValueError):
        evaluate_outbound_policy(
            "sendMessage", operation_mode="dry_run", mention_policy="nobody"
        )

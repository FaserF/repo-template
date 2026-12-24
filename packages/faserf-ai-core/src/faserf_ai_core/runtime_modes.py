"""Shared runtime mode enums and outbound API policy evaluator."""

from __future__ import annotations

from dataclasses import dataclass
from enum import StrEnum


class SystemMode(StrEnum):
    """Global fleet or application system mode."""

    LIVE = "live"
    DEMO = "demo"
    MAINTENANCE = "maintenance"


class OperationMode(StrEnum):
    """Per-group or per-agent operational execution mode."""

    LIVE = "live"
    DRY_RUN = "dry_run"
    LEARN = "learn"


class DryRunMentionPolicy(StrEnum):
    """Controls who may trigger non-destructive replies via explicit mention in dry-run."""

    ADMINS_ONLY = "admins_only"
    EVERYONE = "everyone"
    OFF = "off"


class OutboundActionDecision(StrEnum):
    """Policy verdict for an outbound Telegram or side-effecting API call."""

    ALLOW = "allow"
    INTERCEPT_DRY_RUN = "intercept_dry_run"
    SUPPRESS_LEARN = "suppress_learn"
    BLOCK_MAINTENANCE = "block_maintenance"


TELEGRAM_READ_ONLY_METHODS: frozenset[str] = frozenset(
    {
        "getMe",
        "getChat",
        "getChatMember",
        "getChatAdministrators",
        "getChatMemberCount",
        "getUpdates",
        "getFile",
        "getWebhookInfo",
        "getUserProfilePhotos",
        "getMyCommands",
        "getMyName",
        "getMyDescription",
        "getMyShortDescription",
        "getChatMenuButton",
        "getMyDefaultAdministratorRights",
        "getForumTopicIconStickers",
        "getBusinessConnection",
        "getAvailableGifts",
        "getStarTransactions",
    }
)

TELEGRAM_DESTRUCTIVE_METHODS: frozenset[str] = frozenset(
    {
        "banChatMember",
        "unbanChatMember",
        "restrictChatMember",
        "promoteChatMember",
        "deleteMessage",
        "deleteMessages",
        "pinChatMessage",
        "unpinChatMessage",
        "unpinAllChatMessages",
        "setChatPermissions",
        "approveChatJoinRequest",
        "declineChatJoinRequest",
        "banChatSenderChat",
        "unbanChatSenderChat",
        "leaveChat",
        "setChatTitle",
        "setChatDescription",
        "setChatPhoto",
        "deleteChatPhoto",
        "setChatAdministratorCustomTitle",
        "deleteForumTopic",
        "closeForumTopic",
        "hideGeneralForumTopic",
    }
)

_READ_ONLY_LOWER: frozenset[str] = frozenset(
    method.lower() for method in TELEGRAM_READ_ONLY_METHODS
)
_DESTRUCTIVE_LOWER: frozenset[str] = frozenset(
    method.lower() for method in TELEGRAM_DESTRUCTIVE_METHODS
)


def is_read_only_method(method: str) -> bool:
    """Return ``True`` if ``method`` is a classified read-only Telegram API call."""
    return method.strip().lower() in _READ_ONLY_LOWER


def is_destructive_method(method: str) -> bool:
    """Return ``True`` if ``method`` is a classified destructive Telegram API call."""
    return method.strip().lower() in _DESTRUCTIVE_LOWER


def _normalize_enum[E: StrEnum](value: E | str, enum_cls: type[E]) -> E:
    if isinstance(value, enum_cls):
        return value
    return enum_cls(value.strip().lower())


@dataclass(frozen=True, slots=True)
class ModeDecision:
    """Result of evaluating an outbound API method against active runtime modes."""

    decision: OutboundActionDecision
    reason: str
    is_destructive: bool
    is_read_only: bool
    mention_bypass_used: bool = False


def evaluate_outbound_policy(
    api_method: str,
    operation_mode: OperationMode | str,
    system_mode: SystemMode | str = SystemMode.LIVE,
    mention_policy: DryRunMentionPolicy | str = DryRunMentionPolicy.ADMINS_ONLY,
    is_explicit_mention: bool = False,
    is_sender_admin: bool = False,
) -> ModeDecision:
    """Evaluate whether an outbound API call may execute under the active modes."""
    op_mode = _normalize_enum(operation_mode, OperationMode)
    sys_mode = _normalize_enum(system_mode, SystemMode)
    policy = _normalize_enum(mention_policy, DryRunMentionPolicy)

    read_only = is_read_only_method(api_method)
    destructive = is_destructive_method(api_method)

    if read_only:
        return ModeDecision(
            decision=OutboundActionDecision.ALLOW,
            reason="read_only_method",
            is_destructive=destructive,
            is_read_only=True,
        )

    if sys_mode == SystemMode.MAINTENANCE:
        return ModeDecision(
            decision=OutboundActionDecision.BLOCK_MAINTENANCE,
            reason="system_maintenance",
            is_destructive=destructive,
            is_read_only=False,
        )

    if op_mode == OperationMode.LEARN:
        return ModeDecision(
            decision=OutboundActionDecision.SUPPRESS_LEARN,
            reason="learn_mode_read_only",
            is_destructive=destructive,
            is_read_only=False,
        )

    if op_mode == OperationMode.DRY_RUN:
        if destructive:
            return ModeDecision(
                decision=OutboundActionDecision.INTERCEPT_DRY_RUN,
                reason="dry_run_destructive_blocked",
                is_destructive=True,
                is_read_only=False,
            )
        mention_allowed = is_explicit_mention and (
            policy == DryRunMentionPolicy.EVERYONE
            or (policy == DryRunMentionPolicy.ADMINS_ONLY and is_sender_admin)
        )
        if mention_allowed:
            return ModeDecision(
                decision=OutboundActionDecision.ALLOW,
                reason="dry_run_mention_escape_hatch",
                is_destructive=False,
                is_read_only=False,
                mention_bypass_used=True,
            )
        return ModeDecision(
            decision=OutboundActionDecision.INTERCEPT_DRY_RUN,
            reason="dry_run_intercepted",
            is_destructive=False,
            is_read_only=False,
        )

    return ModeDecision(
        decision=OutboundActionDecision.ALLOW,
        reason="live_mode",
        is_destructive=destructive,
        is_read_only=False,
    )

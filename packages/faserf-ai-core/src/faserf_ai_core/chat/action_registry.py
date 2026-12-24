"""RBAC ActionRegistry with HMAC/TTL confirmation tokens, LLM & Bot API 9.x exports."""

from __future__ import annotations

import hashlib
import hmac
import inspect
import secrets
import time
from collections import defaultdict
from collections.abc import Awaitable, Callable, Mapping, Sequence
from dataclasses import dataclass, field
from enum import IntEnum
from typing import Any

from ..telegram.bot_api9 import ActionButtonSpec, build_inline_keyboard

ActionHandler = Callable[[Mapping[str, Any]], Any | Awaitable[Any]]


class RoleLevel(IntEnum):
    """Hierarchical RBAC role levels shared across Telegram, Hub, and Android."""

    MEMBER = 10
    MODERATOR = 20
    GROUP_ADMIN = 30
    GROUP_OWNER = 40
    INSTANCE_ADMIN = 100


@dataclass(frozen=True, slots=True)
class ActionSpec:
    """Registered executable action with RBAC, HITL confirmation, and routing hints."""

    action_id: str
    label: str
    description: str
    min_role: RoleLevel = RoleLevel.MEMBER
    category: str = "general"
    destructive: bool = False
    parameters_schema: dict[str, Any] = field(
        default_factory=lambda: {"type": "object", "properties": {}}
    )
    callback_data: str | None = None
    keywords_de: tuple[str, ...] = ()
    keywords_en: tuple[str, ...] = ()
    patterns: tuple[str, ...] = ()
    handler: ActionHandler | None = None


class ActionRegistry:
    """Central registry enforcing live RBAC and HMAC/TTL HITL confirmation."""

    def __init__(
        self,
        *,
        secret_key: str | None = None,
        token_ttl_s: int = 300,
        clock: Callable[[], float] | None = None,
    ) -> None:
        self._secret = (secret_key or secrets.token_hex(32)).encode("utf-8")
        self.token_ttl_s = max(10, token_ttl_s)
        self._clock = clock or time.time
        self._actions: dict[str, ActionSpec] = {}

    def register(self, spec: ActionSpec) -> None:
        """Register or replace an action specification."""
        self._actions[spec.action_id] = spec

    def get(self, action_id: str) -> ActionSpec | None:
        """Fetch an action specification by ID."""
        return self._actions.get(action_id)

    def all_actions(self) -> list[ActionSpec]:
        """Return all registered actions in registration order."""
        return list(self._actions.values())

    def can_execute(self, action_id: str, actor_role: RoleLevel | int) -> bool:
        """Return True iff the action exists and ``actor_role`` meets ``min_role``."""
        spec = self._actions.get(action_id)
        if spec is None:
            return False
        return int(actor_role) >= int(spec.min_role)

    def list_for_role(self, actor_role: RoleLevel | int) -> list[ActionSpec]:
        """List actions accessible to ``actor_role``."""
        level = int(actor_role)
        return [s for s in self._actions.values() if level >= int(s.min_role)]

    def _sign(self, payload: str) -> str:
        return hmac.new(
            self._secret, payload.encode("utf-8"), hashlib.sha256
        ).hexdigest()[:24]

    def issue_confirm_token(
        self, action_id: str, actor_id: str, *, ttl_s: int | None = None
    ) -> str:
        """Issue an HMAC-signed, time-limited confirmation token for destructive actions."""
        expires_at = int(self._clock()) + (
            self.token_ttl_s if ttl_s is None else max(1, ttl_s)
        )
        nonce = secrets.token_hex(6)
        payload = f"{action_id}:{actor_id}:{expires_at}:{nonce}"
        sig = self._sign(payload)
        return f"{expires_at}.{nonce}.{sig}"

    def verify_confirm_token(
        self, token: str | None, action_id: str, actor_id: str
    ) -> bool:
        """Verify token integrity, binding to action/actor, and TTL expiration."""
        if not token:
            return False
        parts = token.split(".")
        if len(parts) != 3:
            return False
        expires_str, nonce, supplied_sig = parts
        if not expires_str.isdigit():
            return False
        if int(expires_str) < int(self._clock()):
            return False
        payload = f"{action_id}:{actor_id}:{expires_str}:{nonce}"
        expected = self._sign(payload)
        return hmac.compare_digest(expected, supplied_sig)

    async def execute(
        self,
        action_id: str,
        *,
        actor_id: str,
        actor_role: RoleLevel | int,
        params: Mapping[str, Any] | None = None,
        confirm_token: str | None = None,
    ) -> dict[str, Any]:
        """Execute an action enforcing live RBAC and destructive-action confirmation."""
        spec = self._actions.get(action_id)
        if spec is None:
            return {"ok": False, "status": "not_found", "message": "Aktion unbekannt."}
        if not self.can_execute(action_id, actor_role):
            return {
                "ok": False,
                "status": "forbidden",
                "message": "Du hast nicht genügend Rechte für diese Aktion.",
            }
        if spec.destructive and not self.verify_confirm_token(
            confirm_token, action_id, actor_id
        ):
            token = self.issue_confirm_token(action_id, actor_id)
            return {
                "ok": False,
                "status": "confirmation_required",
                "requires_confirm": True,
                "confirm_token": token,
                "message": f"Bitte bestätige die Aktion: {spec.label}",
            }
        if spec.handler is None:
            return {
                "ok": False,
                "status": "no_handler",
                "message": "Für diese Aktion ist kein Handler hinterlegt.",
            }
        outcome = spec.handler(dict(params or {}))
        if inspect.isawaitable(outcome):
            outcome = await outcome
        return {
            "ok": True,
            "status": "executed",
            "resolved_by": actor_id,
            "result": outcome,
        }

    def export_tool_schemas(
        self, actor_role: RoleLevel | int = RoleLevel.INSTANCE_ADMIN
    ) -> list[dict[str, Any]]:
        """Export OpenAI-compatible function/tool schemas filtered by role."""
        return [
            {
                "type": "function",
                "function": {
                    "name": spec.action_id,
                    "description": spec.description,
                    "parameters": spec.parameters_schema,
                },
            }
            for spec in self.list_for_role(actor_role)
        ]

    def export_inline_cockpit(
        self,
        actor_role: RoleLevel | int,
        *,
        callback_prefix: str = "act",
        columns: int = 2,
    ) -> dict[str, Any]:
        """Export a Bot API 9.x inline keyboard cockpit grouped by action category."""
        grouped: dict[str, list[ActionSpec]] = defaultdict(list)
        for spec in self.list_for_role(actor_role):
            grouped[spec.category].append(spec)
        rows: list[Sequence[ActionButtonSpec]] = []
        width = max(1, columns)
        for category in sorted(grouped):
            buttons = [
                ActionButtonSpec(
                    label=f"⚠️ {s.label}" if s.destructive else s.label,
                    callback_data=(s.callback_data or f"{callback_prefix}:{s.action_id}")[
                        :64
                    ],
                )
                for s in grouped[category]
            ]
            for i in range(0, len(buttons), width):
                rows.append(buttons[i : i + width])
        return build_inline_keyboard(rows)


__all__ = ["ActionHandler", "ActionRegistry", "ActionSpec", "RoleLevel"]

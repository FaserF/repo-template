"""Unit tests for faserf_ai_core.chat modules."""

from __future__ import annotations

import asyncio

from faserf_ai_core.chat import (
    ActionRegistry,
    ActionSpec,
    ChatActionDTO,
    ChatMessageDTO,
    ChatSseEvent,
    ChatThreadDTO,
    LocalIntentRouter,
    RoleLevel,
    SendThreadMessageRequest,
    ThreadActionRequest,
    ThreadActionResponse,
)
from faserf_ai_core.vector import TieredOnnxEmbedder


def test_chat_protocol_dtos_and_sse_roundtrip() -> None:
    thread = ChatThreadDTO(
        id="infra", title="Infra & Ops", badge="🛡️ Infra", unread_count=2
    )
    assert ChatThreadDTO.from_dict(thread.to_dict()).badge == "🛡️ Infra"

    msg = ChatMessageDTO(
        id="m1",
        thread_id="infra",
        role="assistant",
        content="Alles OK",
        expandable_details="Full log",
        actions=[ChatActionDTO(action_id="reboot", label="Restart", destructive=True)],
        occurrence_count=3,
    )
    rehydrated = ChatMessageDTO.from_dict(msg.to_dict())
    assert rehydrated.actions[0].destructive is True
    assert rehydrated.occurrence_count == 3

    req = SendThreadMessageRequest.from_dict(
        {"thread_id": "infra", "message": "Status?"}
    )
    assert req.surface == "hub"
    act_req = ThreadActionRequest.from_dict({"thread_id": "infra", "action_id": "ping"})
    assert act_req.action_id == "ping"
    act_resp = ThreadActionResponse.from_dict({"ok": True, "status": "executed"})
    assert act_resp.ok is True

    sse = ChatSseEvent(
        event="draft", thread_id="infra", data={"text": "Hi"}, event_id="1"
    ).to_sse()
    assert "id: 1\n" in sse
    assert "event: draft\n" in sse
    assert '"thread_id": "infra"' in sse


def test_action_registry_rbac_confirm_and_exports() -> None:
    now = 1_000.0
    registry = ActionRegistry(
        secret_key="unit-test-key", token_ttl_s=60, clock=lambda: now
    )
    registry.register(
        ActionSpec(
            action_id="fleet.status",
            label="Fleet Status",
            description="Show service health",
            min_role=RoleLevel.MEMBER,
            category="infra",
            keywords_de=("status", "dienst"),
            keywords_en=("health", "status"),
            patterns=(r"\b(?:fleet\s+)?status\b",),
            handler=lambda params: {"healthy": True, **params},
        )
    )
    registry.register(
        ActionSpec(
            action_id="stack.restart",
            label="Stack Neustart",
            description="Restart a stack",
            min_role=RoleLevel.INSTANCE_ADMIN,
            category="infra",
            destructive=True,
            keywords_de=("neustart", "stack"),
            keywords_en=("restart", "stack"),
            handler=lambda params: {"restarted": params.get("stack", "default")},
        )
    )

    assert len(registry.list_for_role(RoleLevel.MEMBER)) == 1
    assert len(registry.export_tool_schemas(RoleLevel.INSTANCE_ADMIN)) == 2
    cockpit = registry.export_inline_cockpit(RoleLevel.INSTANCE_ADMIN)
    assert len(cockpit["inline_keyboard"][0]) == 2

    # Member forbidden from destructive admin action
    denied = asyncio.run(
        registry.execute("stack.restart", actor_id="u1", actor_role=RoleLevel.MEMBER)
    )
    assert denied["status"] == "forbidden"

    # Admin requires HMAC/TTL confirm token
    challenge = asyncio.run(
        registry.execute(
            "stack.restart", actor_id="admin", actor_role=RoleLevel.INSTANCE_ADMIN
        )
    )
    assert challenge["requires_confirm"] is True
    token = challenge["confirm_token"]

    # Wrong actor rejected
    assert registry.verify_confirm_token(token, "stack.restart", "other") is False

    # Valid execution
    ok = asyncio.run(
        registry.execute(
            "stack.restart",
            actor_id="admin",
            actor_role=RoleLevel.INSTANCE_ADMIN,
            confirm_token=token,
            params={"stack": "hub"},
        )
    )
    assert ok["ok"] is True
    assert ok["result"] == {"restarted": "hub"}

    # Expired token rejected
    now += 120.0
    assert registry.verify_confirm_token(token, "stack.restart", "admin") is False


def test_local_intent_router_regex_lexical_and_vector() -> None:
    registry = ActionRegistry(secret_key="router-test-key")
    registry.register(
        ActionSpec(
            action_id="fleet.status",
            label="Fleet Status",
            description="Check status of containers and nodes",
            min_role=RoleLevel.MEMBER,
            keywords_de=("status", "zustand", "dienste"),
            keywords_en=("health", "status", "nodes"),
            patterns=(r"^\s*status\s+(?P<target>\w+)\s*$",),
        )
    )
    registry.register(
        ActionSpec(
            action_id="lights.off",
            label="Licht aus",
            description="Turn off living room lights",
            min_role=RoleLevel.MEMBER,
            keywords_de=("licht aus", "lampe ausschalten"),
            keywords_en=("lights off", "turn off lamp"),
        )
    )
    router = LocalIntentRouter(
        registry,
        embedder=TieredOnnxEmbedder(http_url=""),
        min_lexical_score=0.45,
        min_vector_score=0.5,
    )

    m_regex = router.match_sync("status oracle")
    assert m_regex is not None
    assert m_regex.action_id == "fleet.status"
    assert m_regex.method == "regex"
    assert m_regex.args == {"target": "oracle"}

    m_lex = router.match_sync("bitte licht aus machen")
    assert m_lex is not None
    assert m_lex.action_id == "lights.off"
    assert m_lex.method == "lexical"

    m_async = asyncio.run(router.match("turn off lamp"))
    assert m_async is not None
    assert m_async.action_id == "lights.off"

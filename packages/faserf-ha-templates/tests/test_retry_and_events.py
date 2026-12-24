"""Unit tests for faserf_ha_templates retry_outbox, notify_base additions & automation_events."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from typing import Any

from faserf_ha_templates import (
    HERMES_DOMAIN_EVENT_TYPE,
    RETRY_BACKOFF_SCHEDULE_S,
    PersistentRetryOutbox,
    async_emit_hermes_domain_event,
    build_companion_push_payload,
    build_launcher_ws_payload,
    extract_valid_action_ids,
)


def test_extract_valid_action_ids_and_surface_builders() -> None:
    assert extract_valid_action_ids(None) == set()
    assert extract_valid_action_ids({}) == set()

    mixed_payload = {
        "actions": [
            {"id": "ack_door", "label": "Bestätigen"},
            {"action": "URI", "title": "Open", "uri": "https://example.org"},
        ],
        "data": {"actions": [{"action": "snooze_15m", "title": "Snooze"}]},
        "reply_markup": {
            "inline_keyboard": [
                [
                    {"text": "Kopieren", "copy_text": {"text": "abc"}},
                    {"text": "Undo", "callback_data": "autopilot:undo:99"},
                ],
                [{"text": "👍", "callback_data": "fb:up:smarthome"}],
            ]
        },
    }
    ids = extract_valid_action_ids(mixed_payload)
    assert ids == {"ack_door", "snooze_15m", "autopilot:undo:99", "fb:up:smarthome"}

    ws = build_launcher_ws_payload(
        message="Bitte prüfen Sie das **Tor**.",
        title="Garage offen",
        topic="smarthome",
        category="garage",
        triage_tier="urgent",
        actions=[{"id": "close_garage", "label": "Schließen"}],
        reply_markup={
            "inline_keyboard": [[{"text": "👍", "callback_data": "fb:up:garage"}]]
        },
    )
    assert ws["type"] == "faserf.notification"
    assert ws["message"] == "Bitte prüfe das Tor."
    assert set(ws["valid_action_ids"]) == {"close_garage", "fb:up:garage"}

    comp_silent = build_companion_push_payload(
        message="Wäsche fertig",
        title="Waschmaschine",
        topic="smarthome",
        triage_tier="normal",
        silent=True,
        actions=[{"id": "ack_wash", "label": "OK"}],
    )
    assert comp_silent["data"]["channel"] == "faserf_smarthome_silent"
    assert comp_silent["data"]["importance"] == "low"
    assert comp_silent["data"]["push"]["sound"] == "none"
    assert extract_valid_action_ids(comp_silent) == {"ack_wash"}


def test_persistent_retry_outbox_fallback_coalescing_backoff_and_reconcile(
    tmp_path: Path,
) -> None:
    assert RETRY_BACKOFF_SCHEDULE_S == (5.0, 30.0, 120.0, 600.0, 1800.0)
    now = 1_000_000.0
    storage = tmp_path / "outbox.json"
    outbox = PersistentRetryOutbox(storage_path=storage, clock=lambda: now)

    fallback_calls: list[dict[str, Any]] = []

    async def _down_primary(_p: dict[str, Any]) -> None:
        raise ConnectionError("AegisBot unreachable")

    async def _instant_fb(p: dict[str, Any]) -> dict[str, Any]:
        fallback_calls.append(p)
        return {"ok": True, "telegram_message_id": 321}

    # 1. Primary down -> instant fallback executes once & persists
    ok, entry = asyncio.run(
        outbox.async_dispatch_or_enqueue(
            {"topic": "infra", "text": "Node A down", "replace_tag": "node:a"},
            primary_sender=_down_primary,
            instant_fallback=_instant_fb,
            idempotency_key="k-node-1",
            replace_tag="node:a",
        )
    )
    assert ok is False
    assert entry is not None
    assert entry.fallback_alerted is True
    assert entry.reconcile_silent is True
    assert entry.next_retry_ts == now + 5.0
    assert len(fallback_calls) == 1

    # 2. Second alert with different idempotency_key but SAME replace_tag coalesces without re-alerting fallback
    _, coalesced = asyncio.run(
        outbox.async_dispatch_or_enqueue(
            {"topic": "infra", "text": "Node A still down", "replace_tag": "node:a"},
            primary_sender=_down_primary,
            instant_fallback=_instant_fb,
            idempotency_key="k-node-2",
            replace_tag="node:a",
        )
    )
    assert len(outbox) == 1
    assert coalesced is not None
    assert coalesced.occurrence_count == 2
    assert len(fallback_calls) == 1

    # 3. Reload from disk preserves queue & backoff progression
    reloaded = PersistentRetryOutbox(storage_path=storage, clock=lambda: now)
    asyncio.run(reloaded.async_load())
    assert len(reloaded) == 1

    # Health probe returns False -> skips retry without burning attempts
    async def _unhealthy() -> bool:
        return False

    assert (
        asyncio.run(reloaded.async_flush_due(_down_primary, health_probe=_unhealthy))
        == []
    )
    assert reloaded.pending_entries()[0].attempt == 0

    # Advance past 5s backoff; still failing -> schedules 30s -> 120s
    now += 6.0
    asyncio.run(reloaded.async_flush_due(_down_primary))
    e1 = reloaded.pending_entries()[0]
    assert e1.attempt == 1
    assert e1.next_retry_ts == now + 30.0

    # Target health probe recovers -> immediate replay with reconcile_silent=True!
    replayed: list[dict[str, Any]] = []

    async def _recovered_primary(p: dict[str, Any]) -> None:
        replayed.append(p)

    async def _healthy() -> bool:
        return True

    delivered = asyncio.run(
        reloaded.async_flush_due(_recovered_primary, health_probe=_healthy)
    )
    assert len(delivered) == 1
    assert len(reloaded) == 0
    assert replayed[0]["reconcile_silent"] is True
    assert replayed[0]["silent"] is True
    assert replayed[0]["disable_notification"] is True
    assert replayed[0]["occurrence_count"] == 2
    assert replayed[0]["fallback_metadata"]["telegram_message_id"] == 321


def test_async_emit_hermes_domain_event() -> None:
    fired: list[tuple[str, dict[str, Any]]] = []
    fake_hass = SimpleNamespace(
        bus=SimpleNamespace(async_fire=lambda ev, data: fired.append((ev, data)))
    )
    data = asyncio.run(
        async_emit_hermes_domain_event(
            fake_hass,
            "ha_openwrt",
            "wan_failover",
            {"interface": "wanb"},
            severity="urgent",
            area_id="server_rack",
        )
    )
    assert len(fired) == 1
    assert fired[0][0] == HERMES_DOMAIN_EVENT_TYPE
    assert data["domain"] == "ha_openwrt"
    assert data["event_kind"] == "wan_failover"
    assert data["triage_tier"] == "urgent"
    assert data["area_id"] == "server_rack"

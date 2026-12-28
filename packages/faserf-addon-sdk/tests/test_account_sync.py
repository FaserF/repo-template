"""Tests for faserf_addon_sdk.account_sync."""

from __future__ import annotations

from pathlib import Path

from faserf_addon_sdk import LinkedAccountRecord, OidcAccountSyncStore


def test_account_sync_store_round_trip_and_health(tmp_path: Path) -> None:
    store_path = tmp_path / "oidc_sync.json"
    store = OidcAccountSyncStore(store_path)

    empty = store.get_state(now=1000.0)
    assert empty.linked_count == 0
    assert empty.to_dict()["token_health"] == "ok"

    store.upsert(
        LinkedAccountRecord(
            provider="HomeAssistant",
            subject="user-1",
            display_name="Alex",
            token_expires_at=2000.0,
            last_synced_at=990.0,
            scopes=("openid", "profile"),
        )
    )
    store.upsert(
        LinkedAccountRecord(
            provider="jellyfin",
            subject="jf-1",
            token_expires_at=1010.0,
            last_synced_at=995.0,
        )
    )

    reloaded = OidcAccountSyncStore(store_path)
    state = reloaded.get_state(now=1000.0)
    assert state.linked_count == 2
    assert state.healthy_count == 1
    assert state.expired_providers == ("jellyfin",)
    assert state.last_sync_at == 995.0
    assert state.to_dict()["token_health"] == "expiring"

    assert reloaded.unlink("jellyfin") is True
    assert reloaded.unlink("missing") is False
    assert reloaded.get_state(now=1000.0).linked_count == 1

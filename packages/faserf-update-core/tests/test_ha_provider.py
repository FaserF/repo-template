"""Unit tests for HomeAssistantUpdateProvider REST/WS parsing and loop prevention."""

from __future__ import annotations

import pytest
from faserf_update_core import HaUpdateProviderConfig, HomeAssistantUpdateProvider


def test_parse_entity_features_icon_and_loop_guard() -> None:
    core = {
        "entity_id": "update.home_assistant_core_update",
        "state": "on",
        "attributes": {
            "friendly_name": "Home Assistant Core",
            "installed_version": "2026.11.0",
            "latest_version": "2026.12.0",
            "skipped_version": None,
            "supported_features": 31,
            "release_summary": "Summary notes",
            "release_url": "https://example.org/ha",
            "entity_picture": "/api/hassio/icon.png",
            "in_progress": False,
        },
    }
    parsed = HomeAssistantUpdateProvider.parse_single_entity(
        core, ha_base_url="https://ha.example.org", exclude_globs=["update.skip_*"]
    )
    assert parsed is not None
    assert parsed.id == "update.home_assistant_core_update"
    assert parsed.supports_backup is True
    assert parsed.supports_release_notes is True
    assert parsed.supports_specific_version is True
    assert parsed.icon_url == "https://ha.example.org/api/hassio/icon.png"
    assert parsed.is_home_assistant_origin() is True

    # Loop guard: managed_by == smarthome_launcher must be skipped
    loop_item = {
        "entity_id": "update.tv_launcher",
        "state": "on",
        "attributes": {"managed_by": "smarthome_launcher", "friendly_name": "TV Launcher"},
    }
    assert HomeAssistantUpdateProvider.parse_single_entity(loop_item) is None

    # Glob exclude
    excluded = {"entity_id": "update.skip_me", "state": "on", "attributes": {}}
    assert HomeAssistantUpdateProvider.parse_single_entity(excluded, exclude_globs=["update.skip_*"]) is None

    # Up-to-date filtering
    up_to_date = {"entity_id": "update.ok", "state": "off", "attributes": {"in_progress": False}}
    assert HomeAssistantUpdateProvider.parse_single_entity(up_to_date, include_up_to_date=False) is None
    assert HomeAssistantUpdateProvider.parse_single_entity(up_to_date, include_up_to_date=True) is not None


@pytest.mark.asyncio
async def test_install_payload_respects_backup_and_version(monkeypatch: pytest.MonkeyPatch) -> None:
    captured: list[tuple[str, str, dict]] = []

    provider = HomeAssistantUpdateProvider(
        lambda: None,  # type: ignore[arg-type,return-value]
        lambda: HaUpdateProviderConfig(
            ha_url="https://ha.example.org",
            ha_token="tok",
            backup_before_update=True,
            use_websocket=False,
        ),
    )

    async def _fake_call(domain: str, service: str, payload: dict):
        captured.append((domain, service, payload))
        from faserf_update_core import UpdateActionResult

        return UpdateActionResult(ok=True)

    monkeypatch.setattr(provider, "_call_service", _fake_call)
    item = HomeAssistantUpdateProvider.parse_single_entity(
        {
            "entity_id": "update.addon_foo",
            "state": "on",
            "attributes": {"supported_features": 1 + 2 + 8 + 16, "release_summary": "Notes"},
        }
    )
    assert item is not None
    assert (await provider.install_update(item)).ok is True
    assert captured[-1] == ("update", "install", {"entity_id": "update.addon_foo", "backup": True})

    assert (await provider.install_update(item, backup=False, version="1.2.3")).ok is True
    assert captured[-1] == (
        "update",
        "install",
        {"entity_id": "update.addon_foo", "backup": False, "version": "1.2.3"},
    )
    assert await provider.fetch_release_notes(item) == "Notes"

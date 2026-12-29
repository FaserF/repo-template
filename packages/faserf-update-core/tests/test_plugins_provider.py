"""Unit tests for PluginsCatalogUpdateProvider and PluginHubService adapter."""

from __future__ import annotations

import pytest
from faserf_update_core import PluginsCatalogUpdateProvider


class _FakePluginHub:
    def list_plugins(self) -> list[dict]:
        return [
            {
                "slug": "media-hub",
                "name": "Media Hub",
                "description": "Music hub",
                "version": "1.2.0",
                "latest_version": "1.3.0",
                "url": "https://example.invalid/media-hub",
            },
            {
                "slug": "core-shell",
                "name": "Core Shell",
                "version": "2.0.0",
                "latest_version": "2.0.0",
            },
        ]


@pytest.mark.asyncio
async def test_plugins_provider_from_plugin_hub_detects_updates() -> None:
    provider = PluginsCatalogUpdateProvider.from_plugin_hub(_FakePluginHub())
    items = await provider.check_updates({"device_id": "hub_1", "device_name": "Hub"})
    by_id = {i.id: i for i in items}
    assert by_id["plugin:media-hub"].has_update is True
    assert by_id["plugin:media-hub"].installed_version == "1.2.0"
    assert by_id["plugin:media-hub"].latest_version == "1.3.0"
    assert by_id["plugin:core-shell"].has_update is False


@pytest.mark.asyncio
async def test_plugins_provider_legacy_manifests_loader() -> None:
    provider = PluginsCatalogUpdateProvider(lambda: [{"id": "demo", "name": "Demo", "version": "v1.0.0"}])
    items = await provider.check_updates({})
    assert len(items) == 1
    assert items[0].id == "plugin:demo"
    assert items[0].has_update is False


def test_plugins_provider_requires_source() -> None:
    with pytest.raises(ValueError, match="manifests_loader"):
        PluginsCatalogUpdateProvider()

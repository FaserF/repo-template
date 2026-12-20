"""Tests for unified FaserF ecosystem peer discovery and Sentinel hook."""

from __future__ import annotations

import sys
import types
from unittest.mock import AsyncMock, MagicMock

import pytest

sys.path.insert(0, "packages/faserf-ha-templates/src")

from faserf_ha_templates.ecosystem import (  # noqa: E402
    ECOSYSTEM_KEY,
    EVENT_PEER_REGISTERED,
    async_register_faserf_integration,
    get_ecosystem_peers,
)


@pytest.mark.asyncio
async def test_register_and_filter_ecosystem_peers(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    """Verify peer registration, capability filtering, and event emission."""
    ha_ce = types.ModuleType("homeassistant.config_entries")
    ha_ce.SOURCE_INTEGRATION_DISCOVERY = "integration_discovery"  # type: ignore[attr-defined]
    ha_loader = types.ModuleType("homeassistant.loader")

    async def _get_int(_hass: object, domain: str) -> object:
        m = MagicMock()
        m.manifest = {"name": domain.title(), "version": "2.0.0"}
        return m

    ha_loader.async_get_integration = _get_int  # type: ignore[attr-defined]
    monkeypatch.setitem(sys.modules, "homeassistant.config_entries", ha_ce)
    monkeypatch.setitem(sys.modules, "homeassistant.loader", ha_loader)

    hass = MagicMock()
    hass.data = {}
    hass.bus.async_fire = MagicMock()
    hass.config_entries.async_entries.return_value = []
    hass.config_entries.flow.async_progress_by_handler.return_value = []
    hass.config_entries.flow.async_init = AsyncMock()

    entry = MagicMock()
    entry.domain = "grocery_hub"
    entry.entry_id = "e1"

    meta = await async_register_faserf_integration(
        hass,
        entry,
        capabilities={"receipts_producer", "offers_provider"},
        enable_sentinel=False,
        peer_triggers={"finance_hub": {"source": "grocery_hub"}},
    )

    assert meta["domain"] == "grocery_hub"
    assert meta["capabilities"] == ["offers_provider", "receipts_producer"]
    assert ECOSYSTEM_KEY in hass.data
    assert "grocery_hub" in get_ecosystem_peers(hass, "receipts_producer")
    assert get_ecosystem_peers(hass, "receipts_consumer") == {}
    hass.bus.async_fire.assert_called_once()
    assert hass.bus.async_fire.call_args.args[0] == EVENT_PEER_REGISTERED
    hass.config_entries.flow.async_init.assert_awaited_once()

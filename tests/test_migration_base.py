"""Tests for centralized legacy config-entry migration and Marketplace cleanup."""

from __future__ import annotations

import sys
import types
from unittest.mock import AsyncMock, MagicMock

import pytest

sys.path.insert(0, "packages/faserf-ha-templates/src")

from faserf_ha_templates.migration_base import (
    async_cleanup_legacy_marketplace_repos,
    async_migrate_legacy_domain_entries,
)


def _install_ha_stubs(monkeypatch: pytest.MonkeyPatch) -> None:
    ce_mod = types.ModuleType("homeassistant.config_entries")
    ce_mod.ConfigEntryDisabler = types.SimpleNamespace(USER="user")  # type: ignore[attr-defined]
    helpers_mod = types.ModuleType("homeassistant.helpers")
    ir_mod = types.ModuleType("homeassistant.helpers.issue_registry")
    ir_mod.IssueSeverity = types.SimpleNamespace(WARNING="warning")  # type: ignore[attr-defined]
    ir_mod.async_create_issue = MagicMock()  # type: ignore[attr-defined]
    monkeypatch.setitem(sys.modules, "homeassistant.config_entries", ce_mod)
    monkeypatch.setitem(sys.modules, "homeassistant.helpers", helpers_mod)
    monkeypatch.setitem(sys.modules, "homeassistant.helpers.issue_registry", ir_mod)


def _make_entry(entry_id: str, domain: str, title: str, data: dict) -> MagicMock:
    e = MagicMock()
    e.entry_id = entry_id
    e.domain = domain
    e.title = title
    e.data = data
    e.options = {"update_interval": 12}
    e.disabled_by = None
    e.unique_id = f"uid_{entry_id}"
    return e


@pytest.mark.asyncio
async def test_migrate_removes_legacy_entries_by_default(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    _install_ha_stubs(monkeypatch)
    hass = MagicMock()
    hass.data = {}
    rewe = _make_entry("r1", "rewe", "REWE Test", {"market_id": "123"})
    dup = _make_entry("d1", "lidl", "Lidl Dup", {"store_key": "S1"})
    existing_lidl = _make_entry(
        "g1", "grocery_hub", "Lidl", {"provider_type": "lidl", "store_key": "S1"}
    )

    hass.config_entries.async_entries.side_effect = lambda dom: {
        "grocery_hub": [existing_lidl],
        "rewe": [rewe],
        "lidl": [dup],
    }.get(dom, [])
    hass.config_entries.flow.async_init = AsyncMock(
        return_value={"type": "create_entry"}
    )
    hass.config_entries.async_remove = AsyncMock()
    hass.config_entries.async_set_disabled_by = AsyncMock()

    res = await async_migrate_legacy_domain_entries(
        hass,
        target_domain="grocery_hub",
        domain_to_provider={"rewe": "rewe", "lidl": "lidl"},
        dedup_fn=lambda p, d: f"{p}:{d.get('market_id') or d.get('store_key')}",
        cleanup_mode="remove",
        load_legacy_store=False,
    )

    assert res["migrated"] == ["rewe (REWE Test)"]
    assert res["deduplicated"] == ["lidl:d1"]
    assert res["failed"] == []
    assert hass.config_entries.async_remove.await_count == 2
    hass.config_entries.async_set_disabled_by.assert_not_awaited()


@pytest.mark.asyncio
async def test_migrate_disable_mode(monkeypatch: pytest.MonkeyPatch) -> None:
    _install_ha_stubs(monkeypatch)
    hass = MagicMock()
    hass.data = {}
    aldi = _make_entry("a1", "aldi", "ALDI Süd", {"region": "sued"})
    hass.config_entries.async_entries.side_effect = lambda dom: (
        [aldi] if dom == "aldi" else []
    )
    hass.config_entries.flow.async_init = AsyncMock(
        return_value={"type": "create_entry"}
    )
    hass.config_entries.async_remove = AsyncMock()
    hass.config_entries.async_set_disabled_by = AsyncMock()

    res = await async_migrate_legacy_domain_entries(
        hass,
        target_domain="grocery_hub",
        domain_to_provider={"aldi": "aldi"},
        dedup_fn=lambda p, d: f"{p}:{d.get('region')}",
        cleanup_mode="disable",
        load_legacy_store=False,
    )

    assert res["migrated"] == ["aldi (ALDI Süd)"]
    hass.config_entries.async_remove.assert_not_awaited()
    hass.config_entries.async_set_disabled_by.assert_awaited_once_with("a1", "user")


@pytest.mark.asyncio
async def test_cleanup_legacy_marketplace_repos() -> None:
    hass = MagicMock()
    old_repo = MagicMock()
    old_repo.data.full_name = "FaserF/ha-rewe"
    old_repo.data.installed = True
    old_repo.uninstall = AsyncMock()
    old_repo.remove = MagicMock()

    mgr = MagicMock()
    mgr.repositories = {"1": old_repo}
    mgr.async_register_repository = AsyncMock()
    mgr.async_save_to_store = AsyncMock()
    hass.data = {"marketplace": mgr}
    hass.config_entries.async_entries.return_value = []

    changed = await async_cleanup_legacy_marketplace_repos(
        hass,
        ["FaserF/ha-rewe"],
        ensure_repo="FaserF/ha-grocery-hub",
        wait_for_startup=False,
    )
    assert changed is True
    old_repo.uninstall.assert_awaited_once()
    old_repo.remove.assert_called_once()
    mgr.async_register_repository.assert_awaited_once_with(
        "FaserF/ha-grocery-hub", "integration"
    )
    mgr.async_save_to_store.assert_awaited_once()

"""Tests for Wave A HA template fixes: HACS 2.x, self-update lifecycle, PII migration, CI gate."""

from __future__ import annotations

import json
import sys
import types
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock

import pytest

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-update-core" / "src"))
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-ha-templates" / "src"))

from faserf_ha_templates import pii_migration, self_update_base  # noqa: E402
from faserf_ha_templates.self_update_marketplace import (  # noqa: E402
    _read_marketplace_storage_sync,
    is_managed_by_marketplace,
)
from faserf_update_core import CheckResult, ReleaseAsset, ReleaseInfo  # noqa: E402

from scripts.check_ha_integration import check_ha_integration  # noqa: E402


def test_hacs_v2_storage_and_irregular_domain_mapping(tmp_path: Path) -> None:
    storage = tmp_path / ".storage"
    storage.mkdir()
    (storage / "hacs.repositories").write_text(
        json.dumps(
            {
                "data": {
                    "1": {
                        "full_name": "FaserF/ha-chefkoch",
                        "version_installed": "1.2.3",
                    },
                    "2": {
                        "full_name": "FaserF/ha-grocery-deals",
                        "installed_commit": "abcdef1",
                    },
                    "3": {
                        "full_name": "FaserF/ha-tasmota-update",
                        "installed": False,
                    },
                }
            }
        ),
        encoding="utf-8",
    )
    repos, domains, found = _read_marketplace_storage_sync(tmp_path)
    assert found is True
    assert "faserf/ha-chefkoch" in repos
    assert "chefkoch_ha" in domains
    assert "grocery_hub" in domains
    assert "tasmota_fwupdate" not in domains


def test_hacs_v2_list_downloaded_and_irregular_lookup() -> None:
    repo_obj = MagicMock()
    repo_obj.domain = None
    repo_obj.data.full_name = "FaserF/ha-phoenixbad"
    repo_obj.data.domain = None
    repo_obj.data.installed = True
    mgr = MagicMock()
    mgr.repositories.list_all.return_value = []
    mgr.repositories.list_downloaded.return_value = [repo_obj]

    hass = MagicMock()
    hass.data = {"hacs": mgr}
    hass.config_entries.async_entries.return_value = []

    assert is_managed_by_marketplace(hass, "FaserF/ha-phoenixbad", "phoenix_bad") is True
    assert is_managed_by_marketplace(hass, None, "phoenix_bad") is True
    assert is_managed_by_marketplace(hass, "FaserF/ha-other", "other") is False


@pytest.mark.asyncio
async def test_self_update_normalizes_version_refreshes_and_wraps_errors(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    comp = tmp_path / "demo"
    comp.mkdir()
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "demo", "name": "Demo", "version": "1.0.0"}),
        encoding="utf-8",
    )
    hass = MagicMock()
    hass.data = {}
    hass.config.config_dir = str(tmp_path)
    hass.config.path.side_effect = lambda *parts: str(tmp_path.joinpath(*parts))
    hass.config_entries.async_entries.return_value = []
    async def _exec_job(fn, *a):
        return fn(*a)

    hass.async_add_executor_job = _exec_job

    entry = MagicMock(domain="demo", options={})
    entity = self_update_base.FaserFIntegrationSelfUpdateEntity(
        hass,
        entry,
        owner_repo="FaserF/ha-demo",
        component_dir=comp,
        manifest={"domain": "demo", "name": "Demo", "version": "1.0.0"},
    )
    entity.entity_id = "update.demo_update"
    entity.async_write_ha_state = MagicMock()
    self_update_base._MANIFEST_CACHE[comp.resolve()] = {"domain": "demo", "version": "1.0.0"}

    fake_res = CheckResult(
        status="available",
        installed_version="1.0.0",
        target=ReleaseInfo(tag_name="v2.1.0", html_url="https://example.invalid/rel"),
        asset=ReleaseAsset(name="demo.zip", browser_download_url="https://example.invalid/demo.zip"),
        sha256="a" * 64,
    )

    async def _fake_fetch(_session, _owner_repo, cache, **_kw):
        cache.last_result = fake_res
        return cache

    monkeypatch.setattr(self_update_base, "async_get_clientsession", lambda _h: MagicMock())
    monkeypatch.setattr(self_update_base, "async_fetch_github_release", _fake_fetch)
    monkeypatch.setattr(
        self_update_base, "async_install_integration_release", AsyncMock(return_value=tmp_path)
    )

    await entity.async_install("2.1.0", backup=False)
    assert entity._installed == "2.1.0"
    assert entity._attr_installed_version == "2.1.0"
    assert entity._attr_latest_version == "2.1.0"
    assert comp.resolve() not in self_update_base._MANIFEST_CACHE

    monkeypatch.setattr(
        self_update_base,
        "async_install_integration_release",
        AsyncMock(side_effect=RuntimeError("disk full")),
    )
    with pytest.raises(self_update_base.HomeAssistantError, match="disk full"):
        await entity.async_install("2.1.0", backup=False)


@pytest.mark.asyncio
async def test_pii_migration_sanitizes_entry_device_and_entity_respecting_user_names(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    dr_mod = types.ModuleType("homeassistant.helpers.device_registry")
    er_mod = types.ModuleType("homeassistant.helpers.entity_registry")

    dev_auto = MagicMock(id="d1", name="Home alice@home.de")
    dev_auto.name_by_user = None
    dev_user = MagicMock(id="d2", name="Home alice@home.de")
    dev_user.name_by_user = "My Custom Name"
    dev_reg = MagicMock()

    ent_auto_id = "sensor.alice" + "_at_home_de_temp"
    ent_user_id = "sensor.alice" + "_at_home_de_hum"
    ent_auto = MagicMock(entity_id=ent_auto_id)
    ent_auto.name = None
    ent_user = MagicMock(entity_id=ent_user_id)
    ent_user.name = "Custom Hum"
    ent_reg = MagicMock()
    ent_reg.entities = {
        ent_auto.entity_id: ent_auto,
        ent_user.entity_id: ent_user,
    }

    dr_mod.async_get = lambda _h: dev_reg
    dr_mod.async_entries_for_config_entry = lambda _r, _eid: [dev_auto, dev_user]
    er_mod.async_get = lambda _h: ent_reg
    er_mod.async_entries_for_config_entry = lambda _r, _eid: [ent_auto, ent_user]

    helpers_mod = types.ModuleType("homeassistant.helpers")
    ha_mod = types.ModuleType("homeassistant")
    monkeypatch.setitem(sys.modules, "homeassistant", ha_mod)
    monkeypatch.setitem(sys.modules, "homeassistant.helpers", helpers_mod)
    monkeypatch.setitem(sys.modules, "homeassistant.helpers.device_registry", dr_mod)
    monkeypatch.setitem(sys.modules, "homeassistant.helpers.entity_registry", er_mod)

    hass = MagicMock()
    entry = MagicMock(entry_id="e1", title="Account alice@home.de")
    res = await pii_migration.async_sanitize_entry_and_registry(hass, entry, "Clean Account")

    assert res["entry_updated"] is True
    hass.config_entries.async_update_entry.assert_called_once_with(entry, title="Clean Account")
    assert res["devices_updated"] == ["d1"]
    dev_reg.async_update_device.assert_called_once_with("d1", name="Clean Account")
    assert res["entities_updated"] == {ent_auto_id: "sensor.clean_account_temp"}
    ent_reg.async_update_entity.assert_called_once_with(
        ent_auto_id, new_entity_id="sensor.clean_account_temp"
    )


def test_check_ha_integration_catches_and_passes(tmp_path: Path) -> None:
    comp = tmp_path / "custom_components" / "demo"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text('{"domain": "demo"}', encoding="utf-8")
    (comp / "self_update_base.py").write_text("# stub\n", encoding="utf-8")
    (comp / "diagnostics.py").write_text("def dump(): return {}\n", encoding="utf-8")
    (comp / "sensor.py").write_text(
        'DeviceInfo(name="user@private.de")\n', encoding="utf-8"
    )
    (tmp_path / "hacs.json").write_text(
        '{"name": "Demo", "name": "Demo2", "zip_release": false}', encoding="utf-8"
    )
    errs = check_ha_integration(tmp_path)
    joined = "\n".join(errs)
    assert "duplicate key" in joined
    assert "zip_release must be true" in joined
    assert "repairs.py" in joined
    assert "async_redact_data" in joined
    assert "DeviceInfo.name" in joined
    assert "update.py: missing update platform" in joined

    (tmp_path / "hacs.json").write_text(
        json.dumps({"name": "Demo", "zip_release": True, "filename": "demo.zip"}),
        encoding="utf-8",
    )
    (comp / "repairs.py").write_text(
        'if issue_id.startswith("restart_required_"): pass\n', encoding="utf-8"
    )
    (comp / "update.py").write_text(
        "async def async_setup_entry(hass, entry, async_add_entities):\n"
        "    await async_setup_self_update(hass, entry, async_add_entities)\n",
        encoding="utf-8",
    )
    (comp / "diagnostics.py").write_text(
        "from homeassistant.components.diagnostics import async_redact_data\n",
        encoding="utf-8",
    )
    (comp / "sensor.py").write_text('DeviceInfo(name="Demo Hub")\n', encoding="utf-8")
    assert check_ha_integration(tmp_path) == []


def test_check_ha_integration_expanded_fleet_gates(tmp_path: Path) -> None:
    comp = tmp_path / "custom_components" / "demo"
    (comp / "translations").mkdir(parents=True)
    (tmp_path / "hacs.json").write_text(
        json.dumps({"name": "Demo", "zip_release": True, "filename": "demo.zip"}),
        encoding="utf-8",
    )
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "demo", "requirements": []}), encoding="utf-8"
    )
    (comp / "panel_loader.py").write_text(
        "from faserf_ha_templates.panel_loader import async_setup_ha_panel_frontend\n",
        encoding="utf-8",
    )
    (comp / "__init__.py").write_text(
        "from .pii_migration import async_sanitize_entry_and_registry\n"
        "async def async_setup_entry(hass, entry): return True\n",
        encoding="utf-8",
    )
    (comp / "sensor.py").write_text(
        "class DemoSensor(CoordinatorEntity):\n    pass\n"
        "async def async_setup_entry(hass, entry, async_add_entities):\n"
        "    async_add_entities([DemoSensor()], True)\n",
        encoding="utf-8",
    )
    (comp / "self_update_base.py").write_text(
        "class SelfUpdate:\n"
        "    async def async_added_to_hass(self):\n"
        "        await self.async_update()\n"
        "        self.async_on_unload(lambda: self._d.pop('k', None))\n",
        encoding="utf-8",
    )
    (comp / "repairs.py").write_text(
        'if issue_id.startswith("restart_required_"): pass\n', encoding="utf-8"
    )
    bad_strings = {
        "config": {
            "step": {
                "user": {
                    "data": {"host": {"value": "Host"}, "port": "Port"},
                    "data_description": {"orphan": "Orphan"},
                }
            }
        }
    }
    (comp / "strings.json").write_text(json.dumps(bad_strings), encoding="utf-8")
    (comp / "translations" / "en.json").write_text(
        json.dumps({"config": {"step": {"user": {"data": {"host": "Host"}}}}}),
        encoding="utf-8",
    )
    (comp / "translations" / "de.json").write_text(
        json.dumps(bad_strings), encoding="utf-8"
    )

    errs = "\n".join(check_ha_integration(tmp_path))
    assert "unguarded import of 'faserf_ha_templates'" in errs
    assert "must be a plain string" in errs
    assert "orphan key(s)" in errs
    assert "missing data_description tooltip(s)" in errs
    assert "parity mismatch" in errs
    assert "never calls it" in errs
    assert "update_before_add=True" in errs
    assert "without async_create_task" in errs
    assert "returns .pop() result" in errs
    assert "update.py: missing update platform" in errs

    # Clean pass with guarded import, wired migration, non-blocking sensor, valid tooltips
    (comp / "update.py").write_text(
        "async def async_setup_entry(hass, entry, async_add_entities):\n"
        "    await async_setup_self_update(hass, entry, async_add_entities)\n",
        encoding="utf-8",
    )
    (comp / "panel_loader.py").write_text(
        "try:\n"
        "    from faserf_ha_templates.panel_loader import async_setup_ha_panel_frontend\n"
        "except ImportError:\n"
        "    async_setup_ha_panel_frontend = None\n",
        encoding="utf-8",
    )
    (comp / "__init__.py").write_text(
        "from .pii_migration import async_sanitize_entry_and_registry\n"
        "async def async_setup_entry(hass, entry):\n"
        "    await async_sanitize_entry_and_registry(hass, entry, 'Demo')\n"
        "    return True\n",
        encoding="utf-8",
    )
    (comp / "sensor.py").write_text(
        "class DemoSensor(CoordinatorEntity):\n    pass\n"
        "async def async_setup_entry(hass, entry, async_add_entities):\n"
        "    async_add_entities([DemoSensor()])\n",
        encoding="utf-8",
    )
    (comp / "self_update_base.py").write_text(
        "class SelfUpdate:\n"
        "    def _clear(self):\n"
        "        self._d.pop('k', None)\n"
        "    async def async_added_to_hass(self):\n"
        "        if hasattr(self.hass, 'async_create_task'):\n"
        "            self.hass.async_create_task(self.async_update())\n"
        "        else:\n"
        "            await self.async_update()\n"
        "        self.async_on_unload(self._clear)\n",
        encoding="utf-8",
    )
    good_strings = {
        "config": {
            "step": {
                "user": {
                    "data": {"host": "Host", "port": "Port"},
                    "data_description": {"host": "Host URL", "port": "TCP port"},
                }
            }
        }
    }
    for rel in ("strings.json", "translations/en.json", "translations/de.json"):
        (comp / rel).write_text(json.dumps(good_strings), encoding="utf-8")
    assert check_ha_integration(tmp_path) == []
    # Also verify declared manifest requirement allows unguarded import
    (comp / "panel_loader.py").write_text(
        "from faserf_ha_templates.panel_loader import async_setup_ha_panel_frontend\n",
        encoding="utf-8",
    )
    (comp / "manifest.json").write_text(
        json.dumps({"domain": "demo", "requirements": ["faserf-ha-templates==1.0.0"]}),
        encoding="utf-8",
    )
    assert check_ha_integration(tmp_path) == []

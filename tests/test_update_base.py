"""Tests for centralized HA update_base helpers (backed by faserf_update_core)."""

from __future__ import annotations

import hashlib
import io
import json
import sys
import zipfile
from pathlib import Path
from unittest.mock import MagicMock

import pytest

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-update-core" / "src"))
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-ha-templates" / "src"))

from faserf_ha_templates.update_base import (  # noqa: E402
    GitHubReleaseCache,
    _install_zip_sync,
    clamp_latest_version,
    extract_release_summary,
    format_aggregated_release_notes,
    format_fallback_release_notes,
    normalize_version,
    rollback_integration_install,
    version_is_newer,
)
from faserf_update_core import ReleaseInfo  # noqa: E402


def test_normalize_version() -> None:
    assert normalize_version("v1.13.16") == "1.13.16"
    assert normalize_version("V2026.12.0") == "2026.12.0"
    assert normalize_version("1.0.0-alpine (latest)") == "1.0.0"
    assert normalize_version("shielddns-v1.13.18") == "1.13.18"


def test_version_is_newer_calver_and_semver() -> None:
    assert version_is_newer("2026.12.0", "2026.10.0") is True
    assert version_is_newer("2026.10.0", "2026.12.0") is False
    assert version_is_newer("1.5.32", "1.5.30") is True
    assert version_is_newer("v1.13.13", "v1.13.16") is False


def test_version_is_newer_beta_dev_and_mutable_tags() -> None:
    assert version_is_newer("3.1.0", "3.1.0-beta.1") is True
    assert version_is_newer("1.2.0-dev0", "1.1.9") is True
    assert version_is_newer("master", "24f73097", has_update_hint=True) is True
    assert version_is_newer("master", "24f73097", has_update_hint=False) is False
    assert version_is_newer("latest", "1.0.0") is False


def test_clamp_latest_version() -> None:
    assert clamp_latest_version("v1.13.13", "v1.13.16") == "v1.13.16"
    assert clamp_latest_version("v1.13.18", "v1.13.16") == "v1.13.18"


def test_release_summary_and_aggregated_notes() -> None:
    summary = extract_release_summary("First paragraph.\n\nSecond paragraph.")
    assert summary == "First paragraph."
    notes = format_fallback_release_notes(
        "ShieldDNS", "v1.13.16", "v1.13.16", "https://example.com"
    )
    assert notes is not None and "ShieldDNS" in notes
    agg = format_aggregated_release_notes(
        [
            ReleaseInfo(
                tag_name="v1.2.0", published_at="2026-12-20T00:00:00Z", body="New"
            ),
            ReleaseInfo(
                tag_name="v1.1.0", published_at="2026-12-10T00:00:00Z", body="Old"
            ),
        ]
    )
    assert agg is not None and "## v1.2.0" in agg and "## v1.1.0" in agg
    cache = GitHubReleaseCache()
    assert cache.should_fetch() is True


def test_install_zip_swap_and_rollback(tmp_path: Path) -> None:
    cc_dir = tmp_path / "custom_components" / "demo"
    cc_dir.mkdir(parents=True)
    (cc_dir / "manifest.json").write_text(
        json.dumps({"domain": "demo", "version": "1.0.0"}), encoding="utf-8"
    )

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr(
            "demo/manifest.json",
            json.dumps({"domain": "demo", "version": "1.1.0"}),
        )
    zip_path = tmp_path / "demo.zip"
    zip_path.write_bytes(buf.getvalue())
    _ = hashlib.sha256(buf.getvalue()).hexdigest()

    rollback = _install_zip_sync(
        zip_path, config_dir=tmp_path, domain="demo", expected_version="v1.1.0"
    )
    assert rollback.is_dir()
    installed = json.loads((cc_dir / "manifest.json").read_text(encoding="utf-8"))
    assert installed["version"] == "1.1.0"

    assert rollback_integration_install(tmp_path, "demo") is True
    restored = json.loads((cc_dir / "manifest.json").read_text(encoding="utf-8"))
    assert restored["version"] == "1.0.0"

    with pytest.raises(ValueError, match="Manifest version mismatch"):
        _install_zip_sync(
            zip_path, config_dir=tmp_path, domain="demo", expected_version="v2.0.0"
        )
    _ = MagicMock()


def test_self_update_owner_repo_derivation() -> None:
    from faserf_ha_templates.self_update_base import (
        FaserFIntegrationSelfUpdateEntity,
        derive_owner_repo_from_manifest,
    )

    assert (
        derive_owner_repo_from_manifest(
            {"documentation": "https://github.com/FaserF/ha-demo"}
        )
        == "FaserF/ha-demo"
    )
    assert (
        derive_owner_repo_from_manifest(
            {"issue_tracker": "https://github.com/FaserF/ha-demo/issues"}
        )
        == "FaserF/ha-demo"
    )
    assert (
        derive_owner_repo_from_manifest({"documentation": "https://example.com"})
        is None
    )
    assert FaserFIntegrationSelfUpdateEntity is not None


def test_lazy_update_cache_defers_disk_read(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    from faserf_ha_templates.self_update_base import FaserFIntegrationSelfUpdateEntity
    from faserf_update_core import RepoCacheEntry, UpdateCacheStore

    cache_file = tmp_path / ".faserf_update" / "demo-cache.json"
    cache_file.parent.mkdir(parents=True)
    seed = UpdateCacheStore(cache_file)
    seed.set("FaserF/ha-demo", RepoCacheEntry(etag="W/123", fetched_at=100.0))

    calls = 0
    real_read_text = Path.read_text

    def _counting_read_text(self: Path, *args: object, **kwargs: object) -> str:
        nonlocal calls
        if self == cache_file:
            calls += 1
        return real_read_text(self, *args, **kwargs)

    monkeypatch.setattr(Path, "read_text", _counting_read_text)

    hass = MagicMock()
    hass.config.path.return_value = str(cache_file)
    entry = MagicMock(domain="demo", options={})
    entity = FaserFIntegrationSelfUpdateEntity(
        hass,
        entry,
        manifest={
            "domain": "demo",
            "name": "Demo",
            "version": "1.0.0",
            "documentation": "https://github.com/FaserF/ha-demo",
        },
    )
    assert calls == 0
    assert entity._cache.store.get("FaserF/ha-demo").etag == "W/123"
    assert calls == 1


@pytest.mark.asyncio
async def test_self_update_skips_when_managed_by_marketplace(tmp_path: Path) -> None:
    from faserf_ha_templates.self_update_base import (
        async_setup_self_update,
        is_managed_by_marketplace,
    )

    comp = tmp_path / "demo"
    comp.mkdir()
    (comp / "manifest.json").write_text(
        json.dumps(
            {
                "domain": "demo",
                "name": "Demo",
                "version": "1.0.0",
                "issue_tracker": "https://github.com/FaserF/ha-demo/issues",
            }
        ),
        encoding="utf-8",
    )

    repo_obj = MagicMock()
    repo_obj.data.full_name = "FaserF/ha-demo"
    repo_obj.data.installed = True
    manager = MagicMock()
    manager.repositories.list_all.return_value = [repo_obj]

    hass = MagicMock()
    hass.data = {"marketplace": manager}
    hass.config.path.return_value = str(tmp_path / ".faserf_update" / "demo-cache.json")
    hass.config_entries.async_entries.return_value = []
    hass.async_add_executor_job = lambda fn, *a: fn(*a)
    hass.is_running = True
    entry = MagicMock(domain="demo", options={})
    added: list[object] = []

    assert is_managed_by_marketplace(hass, "FaserF/ha-demo") is True
    assert is_managed_by_marketplace(hass, "FaserF/ha-other") is False
    result = await async_setup_self_update(
        hass, entry, added.extend, component_dir=comp
    )
    # Check that Marketplace-present suppresses self-update by default
    assert result is False
    assert added == []


@pytest.mark.asyncio
async def test_self_update_adds_entity_when_not_managed(tmp_path: Path) -> None:
    from faserf_ha_templates.self_update_base import async_setup_self_update

    comp = tmp_path / "demo"
    comp.mkdir()
    (comp / "manifest.json").write_text(
        json.dumps(
            {
                "domain": "demo",
                "name": "Demo",
                "version": "1.0.0",
                "issue_tracker": "https://github.com/FaserF/ha-demo/issues",
            }
        ),
        encoding="utf-8",
    )

    hass = MagicMock()
    hass.data = {}
    hass.config.path.return_value = str(tmp_path / ".faserf_update" / "demo-cache.json")
    hass.config_entries.async_entries.return_value = []
    hass.async_add_executor_job = lambda fn, *a: fn(*a)
    hass.is_running = True
    entry = MagicMock(domain="demo", options={})
    added: list[object] = []

    result = await async_setup_self_update(
        hass, entry, added.extend, component_dir=comp
    )
    assert result is True
    assert len(added) == 1


@pytest.mark.asyncio
async def test_self_update_defers_until_started_when_marketplace_pending(
    tmp_path: Path,
) -> None:
    from faserf_ha_templates.self_update_base import async_setup_self_update

    comp = tmp_path / "demo"
    comp.mkdir()
    (comp / "manifest.json").write_text(
        json.dumps(
            {
                "domain": "demo",
                "name": "Demo",
                "version": "1.0.0",
                "issue_tracker": "https://github.com/FaserF/ha-demo/issues",
            }
        ),
        encoding="utf-8",
    )

    listeners: list[object] = []
    hass = MagicMock()
    hass.data = {}
    hass.config.path.return_value = str(tmp_path / ".faserf_update" / "demo-cache.json")
    hass.config_entries.async_entries.side_effect = lambda d: (
        [MagicMock(runtime_data=None)] if d == "marketplace" else []
    )
    hass.async_add_executor_job = lambda fn, *a: fn(*a)
    hass.is_running = False
    hass.bus.async_listen_once.side_effect = lambda _ev, cb: (
        listeners.append(cb) or (lambda: None)
    )
    entry = MagicMock(domain="demo", options={})
    added: list[object] = []

    # Marketplace is configured, storage hasn't loaded yet, HA still booting -> defers.
    result = await async_setup_self_update(
        hass, entry, added.extend, component_dir=comp
    )
    assert result is False
    assert added == []
    assert len(listeners) == 1

    # Simulate marketplace initializing before EVENT_HOMEASSISTANT_STARTED fires
    repo_obj = MagicMock()
    repo_obj.data.full_name = "FaserF/ha-demo"
    repo_obj.data.installed = True
    manager = MagicMock()
    manager.repositories = {"1": repo_obj}
    hass.data["marketplace"] = manager

    await listeners[0]()  # type: ignore[operator]
    assert added == []


@pytest.mark.asyncio
async def test_self_update_marketplace_storage_and_manual_fallback(
    tmp_path: Path,
) -> None:
    from faserf_ha_templates.self_update_base import async_setup_self_update

    storage = tmp_path / ".storage"
    storage.mkdir()
    (storage / "marketplace.repositories").write_text(
        json.dumps(
            {
                "data": {
                    "1": {
                        "full_name": "FaserF/ha-managed",
                        "domain": "managed_dom",
                        "installed": True,
                    },
                    "2": {
                        "full_name": "FaserF/ha-uninstalled",
                        "domain": "uninstalled_dom",
                        "installed": False,
                    },
                }
            }
        ),
        encoding="utf-8",
    )

    def _make_comp(domain: str, repo: str) -> Path:
        comp = tmp_path / domain
        comp.mkdir(exist_ok=True)
        (comp / "manifest.json").write_text(
            json.dumps(
                {
                    "domain": domain,
                    "name": domain.title(),
                    "version": "1.0.0",
                    "issue_tracker": f"https://github.com/{repo}/issues",
                }
            ),
            encoding="utf-8",
        )
        return comp

    def _make_hass() -> MagicMock:
        hass = MagicMock()
        hass.data = {}
        hass.config.config_dir = str(tmp_path)
        hass.config.path.side_effect = lambda *parts: str(tmp_path.joinpath(*parts))
        hass.config_entries.async_entries.side_effect = lambda d: (
            [MagicMock(runtime_data=None)] if d == "marketplace" else []
        )
        hass.async_add_executor_job = lambda fn, *a: fn(*a)
        hass.is_running = True
        return hass

    # 1. Managed in Marketplace storage (matched by repo or domain) -> suppressed.
    hass = _make_hass()
    added: list[object] = []
    entry = MagicMock(domain="managed_dom", options={})
    res_managed = await async_setup_self_update(
        hass, entry, added.extend, component_dir=_make_comp("managed_dom", "FaserF/ha-managed")
    )
    assert res_managed is False
    assert added == []

    # 2. Manually installed (NOT in Marketplace storage) -> fallback ADDED even with Marketplace configured!
    res_manual = await async_setup_self_update(
        hass,
        MagicMock(domain="manual_dom", options={}),
        added.extend,
        component_dir=_make_comp("manual_dom", "FaserF/ha-manual"),
    )
    assert res_manual is True
    assert len(added) == 1

    # 3. Present in Marketplace catalog with installed=False -> fallback ADDED!
    unload_cbs: list[object] = []
    entry_uninst = MagicMock(domain="uninstalled_dom", options={})
    entry_uninst.async_on_unload.side_effect = unload_cbs.append
    res_uninst = await async_setup_self_update(
        hass,
        entry_uninst,
        added.extend,
        component_dir=_make_comp("uninstalled_dom", "FaserF/ha-uninstalled"),
    )
    assert res_uninst is True
    assert len(added) == 2
    assert hass.data.get("uninstalled_dom_self_update_added") is True
    for cb in unload_cbs:
        cb()  # type: ignore[operator]
    assert "uninstalled_dom_self_update_added" not in hass.data


@pytest.mark.asyncio
async def test_self_update_legacy_hacs_storage(tmp_path: Path) -> None:
    from faserf_ha_templates.self_update_base import async_setup_self_update

    storage = tmp_path / ".storage"
    storage.mkdir()
    (storage / "hacs.repositories").write_text(
        json.dumps(
            {
                "data": {
                    "9": {
                        "full_name": "FaserF/ha-legacy",
                        "domain": "legacy_dom",
                        "installed": True,
                    }
                }
            }
        ),
        encoding="utf-8",
    )
    comp = tmp_path / "legacy_dom"
    comp.mkdir()
    (comp / "manifest.json").write_text(
        json.dumps(
            {
                "domain": "legacy_dom",
                "name": "Legacy",
                "version": "1.0.0",
                "issue_tracker": "https://github.com/FaserF/other-name/issues",
            }
        ),
        encoding="utf-8",
    )
    hass = MagicMock()
    hass.data = {}
    hass.config.config_dir = str(tmp_path)
    hass.config.path.side_effect = lambda *parts: str(tmp_path.joinpath(*parts))
    hass.config_entries.async_entries.return_value = []
    hass.async_add_executor_job = lambda fn, *a: fn(*a)
    hass.is_running = True
    added: list[object] = []

    res = await async_setup_self_update(
        hass, MagicMock(domain="legacy_dom", options={}), added.extend, component_dir=comp
    )
    assert res is False
    assert added == []


@pytest.mark.asyncio
async def test_async_load_component_manifest_uses_executor_and_cache(tmp_path: Path) -> None:
    from faserf_ha_templates.self_update_base import (
        _MANIFEST_CACHE,
        async_load_component_manifest,
    )

    comp = tmp_path / "cached_dom"
    comp.mkdir()
    (comp / "manifest.json").write_text(json.dumps({"domain": "cached_dom", "version": "1.2.3"}), encoding="utf-8")
    _MANIFEST_CACHE.pop(comp.resolve(), None)

    calls: list[str] = []

    async def _fake_exec(fn, *args):
        calls.append(fn.__name__)
        return fn(*args)

    hass = MagicMock()
    hass.async_add_executor_job = _fake_exec

    first = await async_load_component_manifest(hass, comp)
    second = await async_load_component_manifest(hass, comp)
    assert first == {"domain": "cached_dom", "version": "1.2.3"}
    assert second == first
    assert calls == ["load_component_manifest"]

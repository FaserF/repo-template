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

    # Disabled globally whenever Marketplace is installed (unless opted in via enable_self_update).
    result = await async_setup_self_update(
        hass, entry, added.extend, component_dir=comp
    )
    # Check that Marketplace-present suppresses self-update by default
    assert result is False
    assert added == []

    # When explicitly opted in, still defers until HA finishes starting.
    entry_opt_in = MagicMock(domain="demo", options={"enable_self_update": True})
    result_opt = await async_setup_self_update(
        hass, entry_opt_in, added.extend, component_dir=comp
    )
    assert result_opt is False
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

"""Hardening tests for update_base, self_update_base, and self_update_marketplace."""

from __future__ import annotations

import asyncio
import json
import sys
import zipfile
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

import pytest

REPO_ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-update-core" / "src"))
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-ha-templates" / "src"))

from faserf_ha_templates import self_update_base as sub  # noqa: E402
from faserf_ha_templates import self_update_marketplace as sumkt  # noqa: E402
from faserf_ha_templates import update_base as ub  # noqa: E402
from faserf_update_core import CheckResult, ReleaseAsset, ReleaseInfo  # noqa: E402


@pytest.mark.asyncio
@pytest.mark.parametrize("bad_name", ["../evil.zip", "/tmp/evil.zip", "..", ".", ""])
async def test_install_rejects_path_traversal_asset_name(
    tmp_path: Path, bad_name: str
) -> None:
    hass = MagicMock()
    hass.config.config_dir = str(tmp_path)
    result = CheckResult(
        status="available",
        installed_version="1.0.0",
        target=ReleaseInfo(tag_name="v1.1.0"),
        asset=ReleaseAsset(
            name=bad_name,
            browser_download_url="https://example.com/a.zip",
            size=10,
        ),
        sha256="abc123",
    )
    with pytest.raises(ValueError, match="Invalid release asset filename"):
        await ub.async_install_integration_release(
            hass, MagicMock(), owner_repo="FaserF/ha-demo", domain="demo", result=result
        )


@pytest.mark.asyncio
async def test_install_unlinks_zip_via_executor(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    exec_calls = 0

    async def _fake_exec(fn, *args):
        nonlocal exec_calls
        exec_calls += 1
        return fn(*args)

    async def _fake_dl(_session, _url, dest: Path, **_kwargs):
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_bytes(b"zip")

    monkeypatch.setattr(ub, "async_download_verified", _fake_dl)
    monkeypatch.setattr(ub, "_install_zip_sync", lambda *_a, **_kw: tmp_path / "rb")
    monkeypatch.setattr(ub, "_create_restart_repair_issue", lambda *_a, **_kw: None)

    hass = MagicMock()
    hass.config.config_dir = str(tmp_path)
    hass.async_add_executor_job = _fake_exec
    result = CheckResult(
        status="available",
        installed_version="1.0.0",
        target=ReleaseInfo(tag_name="v1.1.0"),
        asset=ReleaseAsset(
            name="demo.zip",
            browser_download_url="https://example.com/demo.zip",
            size=3,
        ),
        sha256="abc123",
    )
    await ub.async_install_integration_release(
        hass, MagicMock(), owner_repo="FaserF/ha-demo", domain="demo", result=result
    )
    assert exec_calls == 2
    assert not (tmp_path / ".faserf_update" / "demo" / "demo.zip").exists()


@pytest.mark.asyncio
async def test_fetch_reuses_update_checker_on_cache(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    created: list[object] = []

    class _FakeChecker:
        def __init__(self, *_a, **_kw) -> None:
            created.append(self)

        async def check(self, *_a, **_kw) -> CheckResult:
            return CheckResult(status="up_to_date", installed_version="1.0.0")

    monkeypatch.setattr(ub, "UpdateChecker", _FakeChecker)
    cache = ub.GitHubReleaseCache(tmp_path / "c.json", lazy=True)
    session = object()
    await ub.async_fetch_github_release(session, "FaserF/ha-demo", cache)  # type: ignore[arg-type]
    await ub.async_fetch_github_release(session, "FaserF/ha-demo", cache)  # type: ignore[arg-type]
    assert len(created) == 1


def test_backup_streams_sha256_and_cleans_tmp_on_error(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    comp = tmp_path / "custom_components" / "demo"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(json.dumps({"domain": "demo"}), encoding="utf-8")

    info = ub.backup_component_dir_sync(tmp_path, "demo", "1.0.0")
    assert info is not None and len(info["sha256"]) == 64

    def _boom(*_a, **_kw):
        raise OSError("disk full")

    monkeypatch.setattr(zipfile.ZipFile, "write", _boom)
    with pytest.raises(OSError, match="disk full"):
        ub.backup_component_dir_sync(tmp_path, "demo", "1.0.1")
    backup_dir = tmp_path / "backups" / "demo"
    assert list(backup_dir.glob("*.tmp")) == []


@pytest.mark.asyncio
async def test_self_update_skips_state_write_when_removed(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    hass = MagicMock()
    hass.config.path.return_value = str(tmp_path / "c.json")
    entry = MagicMock(domain="demo", options={})
    ent = sub.FaserFIntegrationSelfUpdateEntity(
        hass,
        entry,
        manifest={
            "domain": "demo",
            "name": "Demo",
            "version": "1.0.0",
            "issue_tracker": "https://github.com/FaserF/ha-demo/issues",
        },
    )
    ent.entity_id = "update.demo_self_update"
    writes = 0
    ent.async_write_ha_state = lambda: (_ for _ in ()).throw(AssertionError("should not write"))  # type: ignore[method-assign]
    ent.async_remove = AsyncMock()  # type: ignore[method-assign]

    monkeypatch.setattr(sub, "async_get_clientsession", lambda _h: object())
    monkeypatch.setattr(sub, "async_load_marketplace_storage", AsyncMock())
    monkeypatch.setattr(sub, "_should_suppress_self_update", lambda *_a: True)
    monkeypatch.setattr(sub, "_remove_stale_self_update_entity", lambda *_a: None)

    await ent._async_refresh_callback()
    ent.async_remove.assert_awaited_once()
    assert writes == 0


@pytest.mark.asyncio
async def test_async_install_force_refreshes_and_skips_backup_when_up_to_date(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    hass = MagicMock()
    hass.config.config_dir = str(tmp_path)
    hass.config.path.return_value = str(tmp_path / "c.json")
    entry = MagicMock(domain="demo", options={"auto_backup": True})
    ent = sub.FaserFIntegrationSelfUpdateEntity(
        hass,
        entry,
        manifest={
            "domain": "demo",
            "name": "Demo",
            "version": "1.0.0",
            "issue_tracker": "https://github.com/FaserF/ha-demo/issues",
        },
    )
    ent._cache.last_result = CheckResult(status="up_to_date", installed_version="1.0.0")
    forces: list[bool] = []
    backup_called = False

    async def _fake_fetch(*_a, force: bool = False, **_kw):
        forces.append(force)
        return ent._cache

    def _fail_backup(*_a, **_kw):
        nonlocal backup_called
        backup_called = True

    monkeypatch.setattr(sub, "async_get_clientsession", lambda _h: object())
    monkeypatch.setattr(sub, "async_load_marketplace_storage", AsyncMock())
    monkeypatch.setattr(sub, "_should_suppress_self_update", lambda *_a: False)
    monkeypatch.setattr(sub, "async_fetch_github_release", _fake_fetch)
    monkeypatch.setattr(sub, "backup_component_dir_sync", _fail_backup)

    with pytest.raises(sub.HomeAssistantError, match="No installable update available"):
        await ent.async_install(None, True)
    assert forces == [True]
    assert backup_called is False


@pytest.mark.asyncio
async def test_deferred_setup_aborts_if_unloaded_mid_await(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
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
    unload_cbs: list[object] = []
    hass = MagicMock()
    hass.data = {}
    hass.is_running = False
    hass.config.path.return_value = str(tmp_path / "c.json")
    hass.config_entries.async_entries.side_effect = lambda d: (
        [MagicMock(runtime_data=None)] if d == "marketplace" else []
    )
    hass.bus.async_listen_once.side_effect = lambda _ev, cb: (
        listeners.append(cb) or (lambda: None)
    )
    entry = MagicMock(domain="demo", options={})
    entry.async_on_unload.side_effect = unload_cbs.append
    added: list[object] = []

    gate = asyncio.Event()

    async def _slow_load(_hass, force: bool = False):
        if force:
            await gate.wait()

    monkeypatch.setattr(sub, "async_load_marketplace_storage", _slow_load)

    res = await sub.async_setup_self_update(hass, entry, added.extend, component_dir=comp)
    assert res is False
    task = asyncio.create_task(listeners[0]())  # type: ignore[operator]
    await asyncio.sleep(0)
    for cb in unload_cbs:
        cb()  # type: ignore[operator]
    gate.set()
    await task
    assert added == []
    assert "demo_self_update_added" not in hass.data


def test_marketplace_registry_prefix_and_missing_repo_data(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    fake_er = MagicMock()
    fake_er.async_get.return_value.entities = {
        "update.foo_bar": SimpleNamespace(
            domain="update",
            platform="hacs",
            entity_id="update.foo_bar",
            original_name="Foo Bar",
        )
    }
    monkeypatch.setitem(sys.modules, "homeassistant.helpers.entity_registry", fake_er)
    assert sumkt._is_in_marketplace_registry(MagicMock(), "FaserF/ha-foo", "foo") is False

    mgr_none = SimpleNamespace(
        repositories={"1": SimpleNamespace(data=None, domain="demo")}
    )
    mgr_dict_uninst = SimpleNamespace(
        repositories={
            "1": SimpleNamespace(
                data={"full_name": "FaserF/ha-demo", "domain": "demo", "installed": False}
            )
        }
    )
    hass_none = MagicMock(data={"marketplace": mgr_none})
    hass_dict = MagicMock(data={"marketplace": mgr_dict_uninst})
    assert sumkt.is_managed_by_marketplace(hass_none, "FaserF/ha-demo", "demo") is False
    assert sumkt.is_managed_by_marketplace(hass_dict, "FaserF/ha-demo", "demo") is False

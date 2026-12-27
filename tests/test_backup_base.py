"""Tests for centralized backup_base helpers and update-policy-spec.json."""

from __future__ import annotations

import json
import os
import sys
import time
from pathlib import Path
from unittest.mock import MagicMock

import pytest

REPO_ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-ha-templates" / "src"))

from faserf_ha_templates.backup_base import (  # noqa: E402
    EVENT_BACKUP_CREATED,
    archive_directory_to_zip_sync,
    async_write_backup_file,
    prune_backup_dir_sync,
    sanitize_backup_stem,
)
from faserf_ha_templates.update_base import (  # noqa: E402
    backup_component_dir_sync,
    is_security_release_text,
)


def test_update_policy_spec_is_valid_json() -> None:
    spec_path = REPO_ROOT / "shared" / "ecosystem" / "update-policy-spec.json"
    spec = json.loads(spec_path.read_text(encoding="utf-8"))
    assert spec["version"] == "1.0.0"
    for cat in (
        "ha_core_os",
        "ha_addon",
        "faserf_integration",
        "komodo_docker",
        "cloud_database",
        "kubernetes_cluster",
        "host_os_vm",
        "network_firmware",
        "device_firmware",
        "other",
    ):
        assert cat in spec["categories"]
    for preset in ("smart_autonomous", "full_autonomous", "approval_first", "dry_run_shadow"):
        assert preset in spec["presets"]


@pytest.mark.asyncio
async def test_async_write_backup_file_and_event(tmp_path: Path) -> None:
    fired: list[tuple[str, dict]] = []
    hass = MagicMock()
    hass.config.config_dir = str(tmp_path)
    hass.config.path = lambda *parts: str(tmp_path.joinpath(*parts))
    hass.bus.async_fire = lambda ev, data: fired.append((ev, data))
    hass.async_add_executor_job = None
    del hass.async_add_executor_job

    info = await async_write_backup_file(
        hass,
        "demo",
        "router/cfg",
        {"hello": "world"},
        extension="json",
        retention_days=30,
        pre_update=True,
        metadata={"target": "main"},
    )
    assert Path(info["path"]).is_file()
    assert info["domain"] == "demo"
    assert info["pre_update"] is True
    assert len(info["sha256"]) == 64
    assert fired and fired[0][0] == EVENT_BACKUP_CREATED
    assert sanitize_backup_stem("../../evil") == "evil"


def test_prune_backup_dir_keeps_latest(tmp_path: Path) -> None:
    old_file = tmp_path / "old.json"
    new_file = tmp_path / "new.json"
    old_file.write_text("old", encoding="utf-8")
    new_file.write_text("new", encoding="utf-8")
    old_ts = time.time() - 45 * 86400
    os.utime(old_file, (old_ts, old_ts))
    removed = prune_backup_dir_sync(tmp_path, 30, keep_latest=1)
    assert removed == ["old.json"]
    assert new_file.is_file()


def test_backup_component_dir_and_security_regex(tmp_path: Path) -> None:
    comp = tmp_path / "custom_components" / "demo"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text('{"domain":"demo","version":"1.2.3"}', encoding="utf-8")
    info = backup_component_dir_sync(tmp_path, "demo", "1.2.3", retention_days=30)
    assert info is not None and Path(info["path"]).is_file()
    size, digest = archive_directory_to_zip_sync(comp, tmp_path / "out.zip", prefix="demo")
    assert size > 0 and len(digest) == 64
    assert is_security_release_text("Fixes CVE-2026-12345 privilege escalation") is True
    assert is_security_release_text("Minor UI spacing adjustment") is False

"""Unit tests for shared.config_backup.SingleLatestBackupStore."""

from __future__ import annotations

from pathlib import Path

import pytest

from shared.config_backup import SingleLatestBackupStore


def test_single_latest_overwrite_and_sha_dedup(tmp_path: Path) -> None:
    store = SingleLatestBackupStore(tmp_path, max_count=1)
    first = store.save_backup(
        device_id="pixel10",
        raw=b'{"meta":{"schemaVersion":2},"v":1}',
        platform="android_phone",
        content_sha256="1" * 64,
        auto=True,
    )
    assert first["ok"] is True
    assert first["unchanged"] is False
    assert first["backup"]["backup_id"] == "latest"

    same = store.save_backup(
        device_id="pixel10",
        raw=b'{"meta":{"schemaVersion":2},"v":1}',
        platform="android_phone",
        content_sha256="1" * 64,
        auto=True,
    )
    assert same["unchanged"] is True

    updated = store.save_backup(
        device_id="pixel10",
        raw=b"PK\x03\x04fakezip",
        platform="android_phone",
        content_sha256="2" * 64,
        auto=True,
    )
    assert updated["unchanged"] is False
    assert updated["backup"]["format"] == "zip"
    assert len(store.list_device("pixel10")) == 1
    assert (tmp_path / "pixel10" / "latest.meta.json").is_file()
    assert (tmp_path / "pixel10" / "latest.zip").is_file()
    assert not (tmp_path / "pixel10" / "latest.json").exists()

    devices = store.list_devices()
    assert len(devices) == 1
    assert devices[0]["device_id"] == "pixel10"


def test_rejects_traversal_device_id(tmp_path: Path) -> None:
    store = SingleLatestBackupStore(tmp_path)
    with pytest.raises(ValueError):
        store.save_backup(device_id="../evil", raw=b"{}")

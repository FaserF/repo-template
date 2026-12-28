"""Tests for DR guard bundle creation and TelDrive client request headers."""

from __future__ import annotations

import json
import tarfile
from pathlib import Path
from typing import Any
from unittest.mock import MagicMock, patch

from faserf_backup.config import (
    BackupManifest,
    DrGuardConfig,
    ProductSpec,
    RemoteConfig,
)
from faserf_backup.dr_guard import run_dr_backup
from faserf_backup.teldrive_client import TelDriveClient
from test_mirror import FakeRemote


def test_dr_backup_creates_tar_with_dump_keys_and_checksums(tmp_path: Path) -> None:
    key_file = tmp_path / "rclone-teldrive.conf"
    key_file.write_text("[telegram_crypt]\ntype = crypt\n", encoding="utf-8")
    primary = FakeRemote()
    rc = RemoteConfig("p", "rclone", "/tmp/p.conf", "p:backups")
    manifest = BackupManifest(
        state_path=tmp_path / "state.json",
        staging_dir=tmp_path / "staging",
        primary=rc,
        secondary=rc,
        products=(ProductSpec("k", "keys", "keys", "snapshot_dir"),),
        dr_guard=DrGuardConfig(
            enabled=True,
            archive_prefix="teldrive-dr",
            primary_subpath="teldrive-dr",
            keep_primary=1,
            pg_dump_cmd="printf 'SQL-DUMP-CONTENT'",
            pg_dump_filename="teldrive_db.sql.gz",
            include_paths=(str(key_file),),
        ),
    )
    primary.files["teldrive-dr/teldrive-dr_20200101_000000.tar.gz"] = b"stale"

    res = run_dr_backup(manifest, primary)
    assert res.status == "ok"
    assert res.primary_uploaded is True
    assert res.r2_uploaded is False
    assert res.pruned_count == 1
    assert len(primary.files) == 1
    stored_bytes = next(iter(primary.files.values()))
    bundle_path = tmp_path / "verify.tar.gz"
    bundle_path.write_bytes(stored_bytes)
    with tarfile.open(bundle_path, "r:gz") as tar:
        names = set(tar.getnames())
    assert {"teldrive_db.sql.gz", "rclone-teldrive.conf", "SHA256SUMS.txt"} <= names


def test_teldrive_client_sets_idempotency_and_bearer_headers() -> None:
    captured: list[Any] = []

    def _fake_urlopen(req: Any, timeout: int = 30) -> Any:
        captured.append(req)
        cm = MagicMock()
        resp = MagicMock()
        resp.status = 201
        resp.read.return_value = json.dumps({"id": "abc", "secret": "s3cr3t"}).encode("utf-8")
        cm.__enter__.return_value = resp
        return cm

    client = TelDriveClient("http://127.0.0.1:8094", bearer_token="tok-123")
    with patch("urllib.request.urlopen", side_effect=_fake_urlopen):
        res = client.create_api_key("rclone-cli")

    assert res["secret"] == "s3cr3t"
    headers = {k.lower(): v for k, v in captured[0].header_items()}
    assert headers["authorization"] == "Bearer tok-123"
    assert "idempotency-key" in headers
    assert len(headers["idempotency-key"]) == 36

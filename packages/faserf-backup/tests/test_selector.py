"""Tests for deterministic latest-artifact selection."""

from __future__ import annotations

from faserf_backup.config import ProductSpec
from faserf_backup.selector import RemoteEntry, artifact_fingerprint, select_latest


def test_file_pattern_selects_newest_with_sidecar() -> None:
    spec = ProductSpec(
        name="ha",
        source_subpath="homeassistant",
        target_subpath="homeassistant",
        mode="file_pattern",
        pattern="Automatic_backup_*.tar",
        sidecar_suffixes=(".metadata.json",),
    )
    entries = [
        RemoteEntry("Automatic_backup_old.tar", "Automatic_backup_old.tar", 100, "2026-12-20T05:00:00Z", False),
        RemoteEntry("Automatic_backup_old.tar.metadata.json", "Automatic_backup_old.tar.metadata.json", 10, "2026-12-20T05:00:00Z", False),
        RemoteEntry("Automatic_backup_new.tar", "Automatic_backup_new.tar", 200, "2026-12-28T05:00:00Z", False),
        RemoteEntry("Automatic_backup_new.tar.metadata.json", "Automatic_backup_new.tar.metadata.json", 12, "2026-12-28T05:00:00Z", False),
        RemoteEntry("unrelated.txt", "unrelated.txt", 5, "2026-12-29T00:00:00Z", False),
    ]
    artifact = select_latest(entries, spec)
    assert artifact is not None
    assert artifact.primary_name == "Automatic_backup_new.tar"
    assert artifact.entry_names == ("Automatic_backup_new.tar", "Automatic_backup_new.tar.metadata.json")
    assert artifact.total_bytes == 212


def test_dated_dir_selects_newest_directory() -> None:
    spec = ProductSpec("dbs", "databases", "databases", "dated_dir", "20??-??-??")
    entries = [
        RemoteEntry("2026-12-26", "2026-12-26", 0, "2026-12-26T03:40:00Z", True),
        RemoteEntry("2026-12-28", "2026-12-28", 0, "2026-12-28T03:40:00Z", True),
        RemoteEntry("README.txt", "README.txt", 10, "2026-12-29T00:00:00Z", False),
    ]
    artifact = select_latest(entries, spec)
    assert artifact is not None
    assert artifact.primary_name == "2026-12-28"
    fp1 = artifact_fingerprint(artifact)
    assert len(fp1) == 64


def test_snapshot_dir_returns_all_files() -> None:
    spec = ProductSpec("keys", "keys", "keys", "snapshot_dir")
    entries = [
        RemoteEntry("a.tar.gz", "a.tar.gz", 50, "2026-12-28T00:00:00Z", False),
        RemoteEntry("sub/b.sha256", "b.sha256", 10, "2026-12-28T00:00:00Z", False),
        RemoteEntry("sub", "sub", 0, "2026-12-28T00:00:00Z", True),
    ]
    artifact = select_latest(entries, spec)
    assert artifact is not None
    assert artifact.total_bytes == 60
    assert [e.path for e in artifact.entries] == ["a.tar.gz", "sub/b.sha256"]


def test_file_pattern_excludes_matching_sidecar_suffixes() -> None:
    spec = ProductSpec(
        name="cf",
        source_subpath="integrations/cloudflare",
        target_subpath="integrations/cloudflare",
        mode="file_pattern",
        pattern="verify_offload-*.json",
        sidecar_suffixes=(".metadata.json",),
    )
    entries = [
        RemoteEntry("verify_offload-20261227.json", "verify_offload-20261227.json", 94557, "2026-12-27T16:18:50Z", False),
        RemoteEntry(
            "verify_offload-20261227.json.metadata.json",
            "verify_offload-20261227.json.metadata.json",
            317,
            "2026-12-27T16:18:50Z",
            False,
        ),
    ]
    artifact = select_latest(entries, spec)
    assert artifact is not None
    assert artifact.primary_name == "verify_offload-20261227.json"
    assert artifact.entry_names == ("verify_offload-20261227.json", "verify_offload-20261227.json.metadata.json")
    assert artifact.total_bytes == 94874

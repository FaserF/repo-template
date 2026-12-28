"""Tests for TOML manifest loading and validation."""

from __future__ import annotations

from pathlib import Path

import pytest
from faserf_backup.config import load_manifest


def _base_toml(extra: str = "") -> str:
    return f"""
[general]
state_path = "/tmp/state.json"
staging_dir = "/tmp/staging"
min_free_mb = 512

[primary]
name = "p"
binary = "rclone"
config_path = "/tmp/p.conf"
remote_prefix = "p:backups"

[secondary]
name = "s"
binary = "rclone-teldrive"
config_path = "/tmp/s.conf"
remote_prefix = "s:backups"

[[products]]
name = "sys"
source_subpath = "system"
mode = "file_pattern"
pattern = "*.tar.gz"
{extra}
"""


def test_load_valid_manifest_with_env_expansion(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.setenv("TEST_R2_BUCKET", "my-dr-bucket")
    cfg = tmp_path / "fleet.toml"
    cfg.write_text(
        _base_toml(
            """
[dr_guard]
enabled = true
r2_bucket = "${TEST_R2_BUCKET}"
"""
        ),
        encoding="utf-8",
    )
    manifest = load_manifest(cfg)
    assert manifest.primary.target("system") == "p:backups/system"
    assert manifest.products[0].keep_secondary == 1
    assert manifest.dr_guard.r2_bucket == "my-dr-bucket"
    assert manifest.min_free_bytes == 512 * 1024 * 1024


def test_rejects_invalid_mode(tmp_path: Path) -> None:
    cfg = tmp_path / "bad.toml"
    cfg.write_text(_base_toml().replace("file_pattern", "unknown_mode"), encoding="utf-8")
    with pytest.raises(ValueError, match="invalid mode"):
        load_manifest(cfg)


def test_rejects_keep_secondary_zero(tmp_path: Path) -> None:
    cfg = tmp_path / "bad_keep.toml"
    cfg.write_text(_base_toml("keep_secondary = 0"), encoding="utf-8")
    with pytest.raises(ValueError, match="keep_secondary"):
        load_manifest(cfg)

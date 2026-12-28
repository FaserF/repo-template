"""CLI smoke tests for faserf-backup."""

from __future__ import annotations

from pathlib import Path

from faserf_backup.cli import main


def test_cli_validate_example_manifest() -> None:
    example = Path(__file__).resolve().parent.parent / "examples" / "fleet-backup.example.toml"
    rc = main(["validate", "--config", str(example)])
    assert rc == 0


def test_cli_dr_backup_dry_run_disabled(tmp_path: Path) -> None:
    example = Path(__file__).resolve().parent.parent / "examples" / "fleet-backup.example.toml"
    rc = main(["dr-backup", "--config", str(example), "--dry-run"])
    assert rc == 0

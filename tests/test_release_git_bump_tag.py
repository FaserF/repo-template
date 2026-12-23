"""Unit tests for safe partial-glob staging in scripts/release_publish_pkgs.py."""

from __future__ import annotations

import pathlib
import subprocess
import sys

SCRIPTS_DIR = pathlib.Path(__file__).resolve().parent.parent / "scripts"
sys.path.insert(0, str(SCRIPTS_DIR))

import release_publish_pkgs  # noqa: E402


def test_stage_existing_paths_stages_version_with_unmatched_globs(
    tmp_path: pathlib.Path, monkeypatch
) -> None:
    subprocess.run(["git", "init", "-b", "main"], cwd=tmp_path, check=True)
    subprocess.run(
        ["git", "config", "user.name", "Test Bot"], cwd=tmp_path, check=True
    )
    subprocess.run(
        ["git", "config", "user.email", "test@example.com"], cwd=tmp_path, check=True
    )
    version_file = tmp_path / "VERSION"
    version_file.write_text("8.5.1\n", encoding="utf-8")
    subprocess.run(["git", "add", "VERSION"], cwd=tmp_path, check=True)
    subprocess.run(["git", "commit", "-m", "init"], cwd=tmp_path, check=True)

    version_file.write_text("8.6.1\n", encoding="utf-8")
    monkeypatch.chdir(tmp_path)
    staged = release_publish_pkgs._stage_existing_paths(
        (
            "custom_components/*/manifest.json",
            "Cargo.toml",
            "VERSION",
            ".github/ISSUE_TEMPLATE/*.yml",
        )
    )
    assert staged == ["VERSION"]

    diff_names = subprocess.run(
        ["git", "diff", "--cached", "--name-only"],
        cwd=tmp_path,
        check=True,
        capture_output=True,
        text=True,
    ).stdout.splitlines()
    assert diff_names == ["VERSION"]

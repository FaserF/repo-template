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
    subprocess.run(["git", "config", "user.name", "Test Bot"], cwd=tmp_path, check=True)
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


def test_push_head_with_rebase_retry_handles_concurrent_push(
    tmp_path: pathlib.Path, monkeypatch
) -> None:
    import release_publish_git

    bare = tmp_path / "origin.git"
    w1, w2 = tmp_path / "w1", tmp_path / "w2"
    subprocess.run(["git", "init", "--bare", "-b", "main", str(bare)], check=True)
    subprocess.run(["git", "clone", str(bare), str(w1)], check=True)
    for repo in (w1,):
        subprocess.run(["git", "config", "user.name", "Bot"], cwd=repo, check=True)
        subprocess.run(["git", "config", "user.email", "b@e.com"], cwd=repo, check=True)
    (w1 / "VERSION").write_text("0.11.1\n", encoding="utf-8")
    (w1 / "app.txt").write_text("v1\n", encoding="utf-8")
    subprocess.run(["git", "add", "."], cwd=w1, check=True)
    subprocess.run(["git", "commit", "-m", "init"], cwd=w1, check=True)
    subprocess.run(["git", "push", "-u", "origin", "main"], cwd=w1, check=True)
    subprocess.run(["git", "clone", str(bare), str(w2)], check=True)
    subprocess.run(["git", "config", "user.name", "Bot"], cwd=w2, check=True)
    subprocess.run(["git", "config", "user.email", "b@e.com"], cwd=w2, check=True)
    (w1 / "app.txt").write_text("v2\n", encoding="utf-8")
    subprocess.run(["git", "add", "app.txt"], cwd=w1, check=True)
    subprocess.run(["git", "commit", "-m", "concurrent fix"], cwd=w1, check=True)
    subprocess.run(["git", "push", "origin", "main"], cwd=w1, check=True)
    (w2 / "VERSION").write_text("0.11.2\n", encoding="utf-8")
    subprocess.run(["git", "add", "VERSION"], cwd=w2, check=True)
    subprocess.run(["git", "commit", "-m", "chore(release): v0.11.2"], cwd=w2, check=True)
    subprocess.run(["git", "tag", "-f", "v0.11.2"], cwd=w2, check=True)
    monkeypatch.chdir(w2)
    release_publish_git._push_head_with_rebase_retry("main", "v0.11.2")
    assert (w2 / "app.txt").read_text(encoding="utf-8") == "v2\n"
    assert (w2 / "VERSION").read_text(encoding="utf-8") == "0.11.2\n"
    assert subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=w2, text=True).strip() == subprocess.check_output(["git", "rev-parse", "v0.11.2"], cwd=w2, text=True).strip()

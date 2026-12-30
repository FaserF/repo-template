"""Regression tests for release artifact syncing (version_stamp, tokens, sync_gates)."""

from __future__ import annotations

import pathlib
import sys

import pytest

from scripts import release_publish_git


def test_release_stamp_patterns_cover_lockstep_outputs() -> None:
    patterns = set(release_publish_git.RELEASE_STAMP_PATTERNS)
    required = {
        "frontend-template/scaffold/*.template",
        "frontend-template/scaffold/*/package.json.template",
        "frontend-template/shared-tokens/*",
        "frontend-template/ha-ui/tokens.css.ts",
        "frontend-template/ui-core/src/tokens.generated.ts",
        "pages-template/package.json",
        "website-template/package.json",
        "android-packages/design-tokens/src/main/kotlin/de/faserf/tokens/*.kt",
        "packages/FaserF.Jellyfin.Common/FaserF.Jellyfin.Common.csproj",
        "packages/faserf-agy-suite/scripts/gates/*.py",
        "docs/*.md",
        "scripts/fleet_sync/constants.py",
    }
    missing = required - patterns
    assert not missing, f"Missing RELEASE_STAMP_PATTERNS entries: {sorted(missing)}"


def test_sync_repo_template_artifacts_runs_in_order(
    tmp_path: pathlib.Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    (tmp_path / "scripts").mkdir()
    (tmp_path / "VERSION").write_text("12.7.0\n", encoding="utf-8")
    (tmp_path / "scripts" / "version_stamp.py").write_text("", encoding="utf-8")
    (tmp_path / "scripts" / "generate_tokens.mjs").write_text("", encoding="utf-8")
    (tmp_path / "scripts" / "sync_gates.py").write_text("", encoding="utf-8")

    monkeypatch.chdir(tmp_path)
    monkeypatch.setattr(release_publish_git.shutil, "which", lambda name: "/usr/bin/node")
    calls: list[list[str]] = []

    def fake_run(cmd: list[str], *, check: bool = False) -> None:
        assert check is True
        calls.append(cmd)

    monkeypatch.setattr(release_publish_git.subprocess, "run", fake_run)
    release_publish_git._sync_repo_template_artifacts()

    assert calls == [
        [sys.executable, "scripts/version_stamp.py"],
        ["/usr/bin/node", "scripts/generate_tokens.mjs"],
        [sys.executable, "scripts/sync_gates.py"],
    ]


def test_sync_repo_template_artifacts_skips_when_absent(
    tmp_path: pathlib.Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.chdir(tmp_path)
    calls: list[list[str]] = []
    monkeypatch.setattr(
        release_publish_git.subprocess,
        "run",
        lambda cmd, *, check=False: calls.append(cmd),
    )
    release_publish_git._sync_repo_template_artifacts()
    assert calls == []

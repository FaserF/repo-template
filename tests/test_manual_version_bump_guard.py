"""Unit tests for manual_version_bump_guard.py and fleet_sync caller wiring."""

from __future__ import annotations

import subprocess
from pathlib import Path

from scripts import manual_version_bump_guard as guard
from scripts.fleet_sync.callers_ci import get_caller_workflow_manual_bump_guard


def _git(repo: Path, *args: str) -> str:
    return subprocess.check_output(
        ["git", "-C", str(repo), *args],
        text=True,
        encoding="utf-8",
    ).strip()


def _init_repo(tmp_path: Path) -> Path:
    _git(tmp_path, "init")
    _git(tmp_path, "config", "user.name", "Test Bot")
    _git(tmp_path, "config", "user.email", "test@example.com")
    return tmp_path


def test_is_automated_release_commit() -> None:
    assert guard.is_automated_release_commit(
        "🚀 release(nginx): version bump [skip-tests]"
    )
    assert guard.is_automated_release_commit(
        "chore(version): downgrade manual bump [skip-version-guard]"
    )
    assert guard.is_automated_release_commit("chore(release): stamp v8.0.9")
    assert not guard.is_automated_release_commit(
        "feat(ui): tweak button and bump version"
    )


def test_extract_and_replace_versions() -> None:
    assert guard.extract_version("VERSION", "1.2.3\n") == "1.2.3"
    assert guard.replace_version("VERSION", "1.2.3\n", "1.2.3", "1.2.2") == "1.2.2\n"

    yaml_q = 'name: Paseo\nversion: "0.4.1"\nslug: paseo\n'
    assert guard.extract_version("paseo/config.yaml", yaml_q) == "0.4.1"
    assert 'version: "0.4.0"' in guard.replace_version(
        "paseo/config.yaml", yaml_q, "0.4.1", "0.4.0"
    )

    yaml_uq = "name: Nginx\nversion: 0.5.4\n"
    assert guard.extract_version("nginx/config.yaml", yaml_uq) == "0.5.4"
    assert "version: 0.5.3\n" in guard.replace_version(
        "nginx/config.yaml", yaml_uq, "0.5.4", "0.5.3"
    )

    mf = '{"domain": "demo", "version": "2.1.0"}'
    assert guard.extract_version("custom_components/demo/manifest.json", mf) == "2.1.0"
    assert '"version": "2.0.0"' in guard.replace_version(
        "custom_components/demo/manifest.json", mf, "2.1.0", "2.0.0"
    )

    pyproj = '[project]\nname = "demo"\nversion = "1.3.0"\n'
    assert guard.extract_version("pyproject.toml", pyproj) == "1.3.0"
    assert 'version = "1.2.0"' in guard.replace_version(
        "pyproject.toml", pyproj, "1.3.0", "1.2.0"
    )

    cargo = '[package]\nname = "demo"\nversion = "0.2.0"\n'
    assert guard._is_version_file("Cargo.toml") is True
    assert guard.extract_version("Cargo.toml", cargo) == "0.2.0"
    assert 'version = "0.1.9"' in guard.replace_version(
        "Cargo.toml", cargo, "0.2.0", "0.1.9"
    )

    app_id = '{"name": "demo", "version": "3.1.0"}'
    assert guard._is_version_file("app-identity.json") is True
    assert guard.extract_version("app-identity.json", app_id) == "3.1.0"
    assert '"version": "3.0.0"' in guard.replace_version(
        "app-identity.json", app_id, "3.1.0", "3.0.0"
    )

    assert guard._is_version_file("packages/core/pyproject.toml") is True


def test_detect_and_revert_repo_minor_bump(tmp_path: Path) -> None:
    repo = _init_repo(tmp_path)
    (repo / "VERSION").write_text("1.2.3\n", encoding="utf-8")
    (repo / "custom_components" / "demo").mkdir(parents=True)
    (repo / "custom_components" / "demo" / "manifest.json").write_text(
        '{"domain": "demo", "version": "1.2.3"}\n', encoding="utf-8"
    )
    _git(repo, "add", "VERSION", "custom_components/demo/manifest.json")
    _git(repo, "commit", "-m", "initial")
    before = _git(repo, "rev-parse", "HEAD")

    (repo / "VERSION").write_text("1.3.0\n", encoding="utf-8")
    (repo / "custom_components" / "demo" / "manifest.json").write_text(
        '{"domain": "demo", "version": "1.3.0"}\n', encoding="utf-8"
    )
    _git(repo, "add", "VERSION", "custom_components/demo/manifest.json")
    _git(repo, "commit", "-m", "feat: manual bump")
    head = _git(repo, "rev-parse", "HEAD")

    res = guard.detect_and_revert(repo, before, head, "feat: manual bump", apply=True)
    assert res["triggered"] is True
    assert res["mode"] == "repo"
    assert res["old_version"] == "1.2.3"
    assert res["target_version"] == "1.3.0"
    assert res["bump_level"] == "minor"
    assert (repo / "VERSION").read_text(encoding="utf-8").strip() == "1.2.3"
    assert '"version": "1.2.3"' in (
        repo / "custom_components" / "demo" / "manifest.json"
    ).read_text(encoding="utf-8")


def test_detect_and_revert_multi_addon_config_yaml(tmp_path: Path) -> None:
    repo = _init_repo(tmp_path)
    for app, ver in (("paseo", '"0.4.0"'), ("nginx", "0.5.3")):
        (repo / app).mkdir()
        (repo / app / "config.yaml").write_text(
            f"name: {app}\nversion: {ver}\n", encoding="utf-8"
        )
    _git(repo, "add", "paseo/config.yaml", "nginx/config.yaml")
    _git(repo, "commit", "-m", "initial")
    before = _git(repo, "rev-parse", "HEAD")

    (repo / "paseo" / "config.yaml").write_text(
        'name: paseo\nversion: "0.4.1"\n', encoding="utf-8"
    )
    (repo / "nginx" / "config.yaml").write_text(
        "name: nginx\nversion: 0.5.4\n", encoding="utf-8"
    )
    _git(repo, "add", "paseo/config.yaml", "nginx/config.yaml")
    _git(repo, "commit", "-m", "style: accidental bump")
    head = _git(repo, "rev-parse", "HEAD")

    res = guard.detect_and_revert(
        repo, before, head, "style: accidental bump", apply=True
    )
    assert res["triggered"] is True
    assert res["mode"] == "addons"
    assert len(res["addons"]) == 2
    assert 'version: "0.4.0"' in (repo / "paseo" / "config.yaml").read_text(
        encoding="utf-8"
    )
    assert "version: 0.5.3" in (repo / "nginx" / "config.yaml").read_text(
        encoding="utf-8"
    )


def test_detect_skips_downgrade_and_bot_commit(tmp_path: Path) -> None:
    repo = _init_repo(tmp_path)
    (repo / "VERSION").write_text("2.0.0\n", encoding="utf-8")
    _git(repo, "add", "VERSION")
    _git(repo, "commit", "-m", "initial")
    before = _git(repo, "rev-parse", "HEAD")

    (repo / "VERSION").write_text("1.9.0\n", encoding="utf-8")
    _git(repo, "add", "VERSION")
    _git(repo, "commit", "-m", "revert manually")
    head = _git(repo, "rev-parse", "HEAD")

    assert (
        guard.detect_and_revert(repo, before, head, "revert manually", apply=True)[
            "triggered"
        ]
        is False
    )
    assert (
        guard.detect_and_revert(repo, before, head, "🚀 release(x): bump", apply=True)[
            "triggered"
        ]
        is False
    )


def test_caller_workflow_contains_reusable_ref() -> None:
    wf = get_caller_workflow_manual_bump_guard()
    assert "reusable-manual-bump-guard.yml@" in wf
    assert 'release_workflow: "release.yml"' in wf


def test_detect_skips_lockstep_csproj_sync_matching_root_version(tmp_path: Path) -> None:
    repo = _init_repo(tmp_path)
    (repo / "VERSION").write_text("12.5.1\n", encoding="utf-8")
    csproj = repo / "packages" / "Demo" / "Demo.csproj"
    csproj.parent.mkdir(parents=True)
    csproj.write_text("<Project><PropertyGroup><Version>12.5.0</Version></PropertyGroup></Project>\n", encoding="utf-8")
    _git(repo, "add", "VERSION", "packages/Demo/Demo.csproj")
    _git(repo, "commit", "-m", "initial")
    before = _git(repo, "rev-parse", "HEAD")

    csproj.write_text("<Project><PropertyGroup><Version>12.5.1</Version></PropertyGroup></Project>\n", encoding="utf-8")
    _git(repo, "add", "packages/Demo/Demo.csproj")
    _git(repo, "commit", "-m", "fix: sync csproj version stamp")
    head = _git(repo, "rev-parse", "HEAD")

    res = guard.detect_and_revert(repo, before, head, "fix: sync csproj version stamp", apply=True)
    assert res["triggered"] is False
    assert "<Version>12.5.1</Version>" in csproj.read_text(encoding="utf-8")

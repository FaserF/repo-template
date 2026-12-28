"""Tests for centralized tiered pre-commit/commit-msg/pre-push gates and trailer parity."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS))

import check_dockerfile_hygiene  # noqa: E402
import check_encoding  # noqa: E402
import check_kotlin_safety  # noqa: E402
import check_preflight_trailer  # noqa: E402
import gate_refs  # noqa: E402
import install_git_hooks  # noqa: E402
import preflight_gate  # noqa: E402
import prepush_compile_gate  # noqa: E402
import rollout_preflight_config  # noqa: E402
import sync_gates  # noqa: E402


def test_self_tests_pass() -> None:
    assert check_kotlin_safety.self_test() == 0
    assert check_dockerfile_hygiene.self_test() == 0
    assert prepush_compile_gate.self_test() == 0


def test_sync_gates_in_sync() -> None:
    rc, msgs = sync_gates.sync_all(check_only=True)
    assert rc == 0, "\n".join(msgs)


def test_kotlin_kdoc_and_api31_rules(tmp_path: Path) -> None:
    nested = tmp_path / "Nested.kt"
    nested.write_text("/** doc with /* nested */\nfun a() {}\n", encoding="utf-8")
    errs = check_kotlin_safety.scan_kotlin_source(
        nested, nested.read_text(encoding="utf-8")
    )
    assert any("KDOC_NESTED_BLOCK_COMMENT" in e for e in errs), errs

    unclosed = tmp_path / "Unclosed.kt"
    unclosed.write_text("/* never closed\nfun a() {}\n", encoding="utf-8")
    assert any(
        "KDOC_UNCLOSED_BLOCK_COMMENT" in e
        for e in check_kotlin_safety.scan_kotlin_source(
            unclosed, unclosed.read_text(encoding="utf-8")
        )
    )

    api31_bad = tmp_path / "Colors.kt"
    api31_bad.write_text("fun x(w: WallpaperColors) = w.colorHints\n", encoding="utf-8")
    assert any(
        "UNGUARDED_API_31_CALL" in e
        for e in check_kotlin_safety.scan_kotlin_source(
            api31_bad, api31_bad.read_text(encoding="utf-8")
        )
    )

    api31_ok = tmp_path / "ColorsOk.kt"
    api31_ok.write_text(
        "@RequiresApi(Build.VERSION_CODES.S)\nfun x(w: WallpaperColors) = w.colorHints\n",
        encoding="utf-8",
    )
    assert (
        check_kotlin_safety.scan_kotlin_source(
            api31_ok, api31_ok.read_text(encoding="utf-8")
        )
        == []
    )


def test_install_git_hooks_respects_unmanaged(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    repo.mkdir()
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    hook_file = repo / ".git" / "hooks" / "pre-commit"
    hook_file.write_text("#!/bin/sh\necho custom\n", encoding="utf-8")

    res = install_git_hooks.install_hooks(repo, force=False)
    assert res["results"]["pre-commit"] == "skipped-unmanaged"
    assert res["results"]["commit-msg"] == "installed"
    assert res["results"]["pre-push"] == "installed"
    assert install_git_hooks.hooks_status(repo)["hooks"]["pre-commit"] == "unmanaged"

    res2 = install_git_hooks.install_hooks(repo, force=True)
    assert res2["results"]["pre-commit"] == "installed"
    un = install_git_hooks.uninstall_hooks(repo)
    assert un["results"]["pre-commit"] == "removed"
    assert un["results"]["commit-msg"] == "removed"
    assert un["results"]["pre-push"] == "removed"


def test_preflight_gate_tiers_and_new_checks(tmp_path: Path) -> None:
    (tmp_path / "scripts").mkdir()
    (tmp_path / "scripts" / "check-ci-invariants.py").write_text(
        "print('ok')\n", encoding="utf-8"
    )
    (tmp_path / "Dockerfile").write_text("FROM alpine\n", encoding="utf-8")
    (tmp_path / "Main.kt").write_text("fun main() {}\n", encoding="utf-8")
    (tmp_path / "cfg.json").write_text("{}\n", encoding="utf-8")
    tasks_all = preflight_gate.build_checks(
        tmp_path,
        ["Dockerfile", "Main.kt", "cfg.json"],
        run_all=False,
        fix=False,
        cfg={"checks": {}},
        tier="all",
    )
    names_all = {n for n, _ in tasks_all}
    assert {"dockerfile", "kotlin-safety", "ci-invariants", "json-toml"} <= names_all

    tasks_pc = preflight_gate.build_checks(
        tmp_path,
        ["Dockerfile", "Main.kt", "cfg.json"],
        run_all=False,
        fix=False,
        cfg={"checks": {}},
        tier="pre-commit",
    )
    names_pc = {n for n, _ in tasks_pc}
    assert {"dockerfile", "kotlin-safety", "json-toml"} <= names_pc
    assert "ci-invariants" not in names_pc

    tasks_pp = preflight_gate.build_checks(
        tmp_path,
        ["Dockerfile", "Main.kt"],
        run_all=False,
        fix=False,
        cfg={"checks": {}},
        tier="pre-push",
        trailer_verified=True,
    )
    names_pp = {n for n, _ in tasks_pp}
    assert "ci-invariants" in names_pp
    assert "dockerfile" not in names_pp


def test_gate_refs_and_trailer_verification(tmp_path: Path) -> None:
    refs = gate_refs.parse_prepush_stdin(
        f"(delete) {'0' * 40} refs/heads/old {'a' * 40}\n"
    )
    assert len(refs) == 1 and refs[0].is_delete
    files, _, all_del, has_vtag = gate_refs.changed_files_for_push(tmp_path, refs)
    assert files == [] and all_del is True and has_vtag is False

    repo = tmp_path / "gitrepo"
    repo.mkdir()
    subprocess.run(["git", "init"], cwd=repo, check=True, capture_output=True)
    subprocess.run(["git", "config", "user.name", "t"], cwd=repo, check=True)
    subprocess.run(
        ["git", "config", "user.email", "t@example.com"], cwd=repo, check=True
    )
    (repo / "a.txt").write_text("hello\n", encoding="utf-8")
    subprocess.run(["git", "add", "a.txt"], cwd=repo, check=True)
    tree12 = gate_refs.current_tree_sha12(repo, staged=True)
    assert tree12 and len(tree12) == 12
    subprocess.run(
        ["git", "commit", "-m", f"feat: init\n\nPreflight-Gate: pass ({tree12})"],
        cwd=repo,
        check=True,
        capture_output=True,
    )
    ok, reason = check_preflight_trailer.verify_trailer(repo, actor="FaserF")
    assert ok is True and reason == f"matched:{tree12}"
    ok_fork, r_fork = check_preflight_trailer.verify_trailer(
        repo, actor="FaserF", is_fork_pr=True
    )
    assert ok_fork is False and r_fork == "fork-pr"
    ok_other, r_other = check_preflight_trailer.verify_trailer(repo, actor="randomuser")
    assert ok_other is False and "untrusted-actor" in r_other

    (repo / "a.txt").write_text("changed\n", encoding="utf-8")
    subprocess.run(["git", "add", "a.txt"], cwd=repo, check=True)
    subprocess.run(
        ["git", "commit", "-m", f"feat: stale\n\nPreflight-Gate: pass ({tree12})"],
        cwd=repo,
        check=True,
        capture_output=True,
    )
    ok_stale, r_stale = check_preflight_trailer.verify_trailer(repo, actor="FaserF")
    assert ok_stale is False and r_stale.startswith("missing-or-stale:")


def test_check_encoding_files_subset(tmp_path: Path) -> None:
    (tmp_path / "good.md").write_text("# OK\n", encoding="utf-8")
    (tmp_path / "bad.md").write_text("# ?? Bad\n", encoding="utf-8")
    assert check_encoding.scan_files(tmp_path, ["good.md"]) == []
    assert len(check_encoding.scan_files(tmp_path, ["bad.md"])) == 1


def test_slim_preflight_block_and_skip_missing_sdks(tmp_path: Path) -> None:
    (tmp_path / "custom_components" / "demo" / "translations").mkdir(parents=True)
    (tmp_path / "custom_components" / "demo" / "__init__.py").write_text(
        "", encoding="utf-8"
    )
    redundant = {
        "enabled": True,
        "profile": "ha-integration",
        "autofix": True,
        "checks": {
            "ruff": True,
            "mypy": False,
            "markdownlint": True,
            "line_limit": True,
            "private_data": True,
            "i18n": True,
            "ux_compliance": False,
            "yamllint": True,
        },
        "skip_ha_live_paths": list(rollout_preflight_config.SKIP_HA_LIVE_PATHS),
    }
    assert rollout_preflight_config.slim_preflight_block(tmp_path, redundant) is None
    with_override = {**redundant, "checks": {**redundant["checks"], "i18n": False}}
    assert rollout_preflight_config.slim_preflight_block(tmp_path, with_override) == {
        "checks": {"i18n": False}
    }
    assert rollout_preflight_config.slim_preflight_block(
        tmp_path, {"enabled": False}
    ) == {"enabled": False}


def test_workflows_contain_diff_scoped_gates_and_ai_solver_dedup() -> None:
    linter_yml = (ROOT / ".github" / "workflows" / "reusable-linter.yml").read_text(
        encoding="utf-8"
    )
    assert "Verify Preflight-Gate Trailer" in linter_yml
    assert "Kotlin Safety & KDoc Guard (Diff-Scoped)" in linter_yml
    assert "Dockerfile Hygiene Guard (Diff-Scoped)" in linter_yml
    assert "Repo-Local CI Invariants Gate" in linter_yml
    assert "preflight.checks.kotlin_safety" in linter_yml
    assert "preflight.checks.dockerfile_hygiene" in linter_yml

    solver_yml = (ROOT / ".github" / "workflows" / "ai-solver.yml").read_text(
        encoding="utf-8"
    )
    assert "github.actor != 'faserf-hermes-agent[bot]'" in solver_yml
    assert "github.event.workflow_run.head_sha" in solver_yml

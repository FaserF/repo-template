"""Tests for v11.5 CI guardrails: KDoc/API31, Dockerfile hygiene, pre-push compile & ai-solver dedup."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SCRIPTS = ROOT / "scripts"
sys.path.insert(0, str(SCRIPTS))

import check_dockerfile_hygiene  # noqa: E402
import check_kotlin_safety  # noqa: E402
import install_git_hooks  # noqa: E402
import preflight_gate  # noqa: E402
import prepush_compile_gate  # noqa: E402


def test_self_tests_pass() -> None:
    assert check_kotlin_safety.self_test() == 0
    assert check_dockerfile_hygiene.self_test() == 0
    assert prepush_compile_gate.self_test() == 0


def test_kotlin_kdoc_and_api31_rules(tmp_path: Path) -> None:
    nested = tmp_path / "Nested.kt"
    nested.write_text("/** doc with /* nested */\nfun a() {}\n", encoding="utf-8")
    errs = check_kotlin_safety.scan_kotlin_source(nested, nested.read_text(encoding="utf-8"))
    assert any("KDOC_NESTED_BLOCK_COMMENT" in e for e in errs), errs

    unclosed = tmp_path / "Unclosed.kt"
    unclosed.write_text("/* never closed\nfun a() {}\n", encoding="utf-8")
    assert any("KDOC_UNCLOSED_BLOCK_COMMENT" in e for e in check_kotlin_safety.scan_kotlin_source(unclosed, unclosed.read_text(encoding="utf-8")))

    api31_bad = tmp_path / "Colors.kt"
    api31_bad.write_text("fun x(w: WallpaperColors) = w.colorHints\n", encoding="utf-8")
    assert any("UNGUARDED_API_31_CALL" in e for e in check_kotlin_safety.scan_kotlin_source(api31_bad, api31_bad.read_text(encoding="utf-8")))

    api31_ok = tmp_path / "ColorsOk.kt"
    api31_ok.write_text("@RequiresApi(Build.VERSION_CODES.S)\nfun x(w: WallpaperColors) = w.colorHints\n", encoding="utf-8")
    assert check_kotlin_safety.scan_kotlin_source(api31_ok, api31_ok.read_text(encoding="utf-8")) == []


def test_install_git_hooks_respects_unmanaged(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    repo.mkdir()
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    hook_file = repo / ".git" / "hooks" / "pre-commit"
    hook_file.write_text("#!/bin/sh\necho custom\n", encoding="utf-8")

    res = install_git_hooks.install_hooks(repo, force=False)
    assert res["results"]["pre-commit"] == "skipped-unmanaged"
    assert res["results"]["pre-push"] == "installed"
    assert install_git_hooks.hooks_status(repo)["hooks"]["pre-commit"] == "unmanaged"

    res2 = install_git_hooks.install_hooks(repo, force=True)
    assert res2["results"]["pre-commit"] == "installed"
    un = install_git_hooks.uninstall_hooks(repo)
    assert un["results"]["pre-commit"] == "removed"
    assert un["results"]["pre-push"] == "removed"


def test_preflight_gate_builds_new_checks(tmp_path: Path) -> None:
    (tmp_path / "scripts").mkdir()
    (tmp_path / "scripts" / "check-ci-invariants.py").write_text("print('ok')\n", encoding="utf-8")
    (tmp_path / "Dockerfile").write_text("FROM alpine\n", encoding="utf-8")
    (tmp_path / "Main.kt").write_text("fun main() {}\n", encoding="utf-8")
    tasks = preflight_gate.build_checks(
        tmp_path,
        ["Dockerfile", "Main.kt"],
        run_all=False,
        fix=False,
        cfg={"checks": {}},
    )
    names = {n for n, _ in tasks}
    assert "dockerfile" in names
    assert "kotlin-safety" in names
    assert "ci-invariants" in names


def test_workflows_contain_diff_scoped_gates_and_ai_solver_dedup() -> None:
    linter_yml = (ROOT / ".github" / "workflows" / "reusable-linter.yml").read_text(encoding="utf-8")
    assert "Kotlin Safety & KDoc Guard (Diff-Scoped)" in linter_yml
    assert "Dockerfile Hygiene Guard (Diff-Scoped)" in linter_yml
    assert "Repo-Local CI Invariants Gate" in linter_yml
    assert "preflight.checks.kotlin_safety" in linter_yml
    assert "preflight.checks.dockerfile_hygiene" in linter_yml

    solver_yml = (ROOT / ".github" / "workflows" / "ai-solver.yml").read_text(encoding="utf-8")
    assert "github.actor != 'faserf-hermes-agent[bot]'" in solver_yml
    assert "github.event.workflow_run.head_sha" in solver_yml

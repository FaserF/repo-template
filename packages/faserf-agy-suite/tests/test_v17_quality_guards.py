"""Unit tests for faserf-agy-suite v1.7.0 quality guards, Protocol 413 & hooks CLI."""

from __future__ import annotations

import json
import subprocess
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import command_rules  # noqa: E402
import git_hooks_manager  # noqa: E402
import hook_stop_sync  # noqa: E402
import quality_guards  # noqa: E402


def _init_git_repo(repo: Path) -> None:
    repo.mkdir(parents=True, exist_ok=True)
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(["git", "config", "user.name", "Test"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(["git", "config", "user.email", "t@example.com"], cwd=str(repo), check=True, capture_output=True)


def test_protocol_413_and_pull_rebase_rules() -> None:
    assert command_rules.evaluate_command("git add -A")["decision"] == "deny"
    assert command_rules.evaluate_command("git add --all")["decision"] == "deny"
    assert command_rules.evaluate_command("git add .")["decision"] == "deny"
    assert command_rules.evaluate_command("git add ./")["decision"] == "deny"
    assert command_rules.evaluate_command("git add src/app.py") is None

    assert command_rules.evaluate_command("git stash")["decision"] == "deny"
    assert command_rules.evaluate_command("git stash push -m wip")["decision"] == "deny"
    assert command_rules.evaluate_command("git stash pop")["decision"] == "deny"
    assert command_rules.evaluate_command("git stash list") is None
    assert command_rules.evaluate_command("git stash show") is None

    pull_hint = command_rules.evaluate_command("git pull origin main")
    assert pull_hint and pull_hint["decision"] == "allow" and "--rebase" in pull_hint["reason"]
    assert command_rules.evaluate_command("git pull --rebase origin main") is None
    assert command_rules.evaluate_command("git pull --ff-only origin main") is None

    # Higher severity deny must win over allow hint in chained commands
    chained = command_rules.evaluate_command("git pull origin main && git add -A")
    assert chained and chained["decision"] == "deny"

    # Toggle off disables Protocol 413
    assert command_rules.evaluate_command("git add -A", protocol_413_guard_enabled=False) is None
    assert command_rules.evaluate_command("git pull origin main", pull_rebase_nudge_enabled=False) is None


def test_extract_git_commit_cwd(tmp_path: Path) -> None:
    assert command_rules.extract_git_commit_cwd("git commit -m ok", str(tmp_path)) == tmp_path
    assert command_rules.extract_git_commit_cwd("git commit --dry-run -m ok", str(tmp_path)) is None
    sub = tmp_path / "sub"
    assert command_rules.extract_git_commit_cwd(f"git -C {sub} commit -m ok", str(tmp_path)) == sub
    assert command_rules.extract_git_commit_cwd("cd sub && git commit -m ok", str(tmp_path)) == sub


def test_single_file_guards(tmp_path: Path) -> None:
    bad_kt = tmp_path / "Bad.kt"
    bad_kt.write_text("/** See https://example.com/* nested */\nfun ok() {}\n", encoding="utf-8")
    errs_kt = quality_guards.check_single_file(bad_kt, tmp_path)
    assert any("KDOC_NESTED_BLOCK_COMMENT" in e for e in errs_kt), errs_kt

    good_kt = tmp_path / "Good.kt"
    good_kt.write_text("/** Clean KDoc */\nfun ok() {}\n", encoding="utf-8")
    assert quality_guards.check_single_file(good_kt, tmp_path) == []

    big_py = tmp_path / "big.py"
    big_py.write_text("x = 1\n" * 505, encoding="utf-8")
    assert any("FILE_LINE_LIMIT" in e for e in quality_guards.check_single_file(big_py, tmp_path))

    bad_py = tmp_path / "bad.py"
    bad_py.write_text(
        "def f():\n"
        "    try:\n"
        "        1 / 0\n"
        "    except ZeroDivisionError as exc:\n"
        "        raise exc\n"
        "def g():\n"
        "    try:\n"
        "        pass\n"
        "    except ValueError:\n"
        "        pass\n",
        encoding="utf-8",
    )
    py_errs = quality_guards.check_single_file(bad_py, tmp_path)
    assert any("PY_BARE_RERAISE" in e for e in py_errs), py_errs
    assert any("PY_SILENT_EXCEPT" in e for e in py_errs), py_errs


def test_pre_tool_post_tool_and_stop_hooks(tmp_path: Path, monkeypatch) -> None:
    repo = tmp_path / "repo"
    _init_git_repo(repo)
    clean = repo / "ok.py"
    clean.write_text("VALUE = 1\n", encoding="utf-8")
    subprocess.run(["git", "add", "ok.py"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(["git", "commit", "-m", "init"], cwd=str(repo), check=True, capture_output=True)

    # PreToolUse blocks staged bad file
    bad = repo / "broken.kt"
    bad.write_text("/** Nested /* comment */\nfun x() {}\n", encoding="utf-8")
    subprocess.run(["git", "add", "broken.kt"], cwd=str(repo), check=True, capture_output=True)
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    pre_in = json.dumps({"toolCall": {"name": "run_command", "args": {"CommandLine": "git commit -m bad"}}, "cwd": str(repo)})
    pre_res = subprocess.run(
        [sys.executable, str(SUITE_ROOT / "scripts" / "hook_pre_tool_nudge.py")],
        input=pre_in, text=True, capture_output=True, check=True,
    )
    pre_out = json.loads(pre_res.stdout)
    assert pre_out["decision"] == "deny" and "KDOC_NESTED_BLOCK_COMMENT" in pre_out["reason"]

    # PostToolUse returns overwriteResult warning on bad edit, {} on clean edit
    post_bad = json.dumps({"toolCall": {"name": "write_file", "args": {"Path": str(bad)}}, "cwd": str(repo)})
    pb_res = subprocess.run(
        [sys.executable, str(SUITE_ROOT / "scripts" / "hook_post_tool_audit.py")],
        input=post_bad, text=True, capture_output=True, check=True,
    )
    assert "ADVISORY WARNING" in json.loads(pb_res.stdout).get("overwriteResult", "")

    post_ok = json.dumps({"toolCall": {"name": "write_file", "args": {"Path": str(clean)}}, "cwd": str(repo)})
    po_res = subprocess.run(
        [sys.executable, str(SUITE_ROOT / "scripts" / "hook_post_tool_audit.py")],
        input=post_ok, text=True, capture_output=True, check=True,
    )
    assert json.loads(po_res.stdout) == {}

    # Stop gate catches >500-line modified tracked file
    clean.write_text("VALUE = 1\n" * 510, encoding="utf-8")
    cfg = {"modules": {"guardrails": {"stop_gate_enabled": True, "stop_gate_max_blocks": 2}}}
    stop_res = hook_stop_sync.evaluate_stop_gate({"cwd": str(repo), "executionNum": 0, "terminationReason": "NO_TOOL_CALL"}, suite_cfg=cfg)
    assert stop_res["decision"] == "continue"
    assert "FILE_LINE_LIMIT" in stop_res["reason"]


def test_git_hooks_manager_install_and_status(tmp_path: Path) -> None:
    repo = tmp_path / "proj"
    _init_git_repo(repo)
    assert git_hooks_manager.hooks_status(repo)["hooks"]["pre-commit"] == "missing"
    res = git_hooks_manager.install_repo_hooks(repo)
    assert res["ok"] is True
    assert res["results"]["pre-commit"] == "installed"
    assert res["results"]["pre-push"] == "installed"
    st = git_hooks_manager.hooks_status(repo)
    assert st["hooks"]["pre-commit"] == "managed"
    assert st["hooks"]["pre-push"] == "managed"

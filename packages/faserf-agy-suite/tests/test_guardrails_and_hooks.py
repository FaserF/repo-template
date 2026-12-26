"""Unit tests for v1.6 lifecycle hooks, command/reviewer safety guards, stop gate & compaction watch."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import command_rules  # noqa: E402
import hook_compaction_watch  # noqa: E402
import hook_post_tool_audit  # noqa: E402
import hook_session_start  # noqa: E402
import hook_stop_sync  # noqa: E402
import project_state  # noqa: E402
import review_state  # noqa: E402
import workspace_state  # noqa: E402


def test_command_rules_blocks_and_asks() -> None:
    assert command_rules.evaluate_command("git commit --no-verify -m x")["decision"] == "deny"
    assert command_rules.evaluate_command("git -c core.hooksPath=/tmp commit -m x")["decision"] == "deny"
    assert command_rules.evaluate_command("git push --force origin main")["decision"] == "deny"
    assert command_rules.evaluate_command("git push --delete origin master")["decision"] == "deny"
    assert command_rules.evaluate_command("git reset --hard HEAD~1")["decision"] == "deny"
    assert command_rules.evaluate_command("rm -rf /")["decision"] == "deny"
    assert command_rules.evaluate_command("bash -c 'rm -rf ~'")["decision"] == "deny"

    assert command_rules.evaluate_command("git push --force origin feature/x")["decision"] == "force_ask"
    assert command_rules.evaluate_command("git push --mirror origin")["decision"] == "force_ask"
    assert command_rules.evaluate_command("git clean -fd")["decision"] == "force_ask"
    assert command_rules.evaluate_command("git status --short") is None


def test_reviewer_and_swarm_model_gates(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    repo = tmp_path / "repo"
    repo.mkdir()
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    (repo / "a.txt").write_text("hi\n", encoding="utf-8")
    subprocess.run(["git", "add", "a.txt"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(
        ["git", "-c", "user.name=Test", "-c", "user.email=t@example.com", "commit", "-m", "init"],
        cwd=str(repo),
        check=True,
        capture_output=True,
    )

    assert command_rules.evaluate_reviewer_or_swarm_call(
        "invoke_subagent", {"TypeName": "blind-edge-hunter"}, cwd=str(repo), reviewer_gate_enabled=True
    )["decision"] == "deny"

    assert command_rules.evaluate_reviewer_or_swarm_call(
        "swarm", {"action": "add", "name": "worker-1"}, require_explicit_swarm_model=True
    )["decision"] == "deny"
    assert command_rules.evaluate_reviewer_or_swarm_call(
        "swarm", {"action": "add", "name": "monitor"}, require_explicit_swarm_model=True
    ) is None

    assert command_rules.evaluate_reviewer_or_swarm_call(
        "swarm", {"action": "add", "name": "blind-edge-hunter", "model": "flash_lite"}, cwd=str(repo), reviewer_gate_enabled=True
    )["decision"] == "deny"
    assert command_rules.evaluate_reviewer_or_swarm_call(
        "swarm", {"action": "add", "name": "blind-edge-hunter", "model": "gemini-4-neon-high"}, cwd=str(repo), reviewer_gate_enabled=True
    )["decision"] == "deny"

    review_state.record_swarm_handoff(repo, lens="blind", model="gemini-4-neon-high")
    assert command_rules.evaluate_reviewer_or_swarm_call(
        "swarm", {"action": "add", "name": "blind-edge-hunter", "model": "gemini-4-neon-high"}, cwd=str(repo), reviewer_gate_enabled=True
    ) is None


def test_stop_gate_checks_adr_index_diff_and_loop_breaker(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    repo.mkdir()
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    (repo / "app.ts").write_text("export const x = 1;\n", encoding="utf-8")
    subprocess.run(["git", "add", "app.ts"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(
        ["git", "-c", "user.name=Test", "-c", "user.email=t@example.com", "commit", "-m", "init"],
        cwd=str(repo),
        check=True,
        capture_output=True,
    )

    adr_dir = repo / "docs" / "adr"
    adr_dir.mkdir(parents=True)
    (adr_dir / "ADR-001-choice.md").write_text("# ADR-001\n", encoding="utf-8")
    (repo / "app.ts").write_text("export const x = 1;\n// TODO: fix later\nit.only('x', () => {});\n", encoding="utf-8")

    cfg = {"modules": {"guardrails": {"stop_gate_enabled": True, "stop_gate_max_blocks": 2}}}
    blocked = hook_stop_sync.evaluate_stop_gate({"workspacePaths": [str(repo)], "executionNum": 0, "terminationReason": "NO_TOOL_CALL"}, suite_cfg=cfg)
    assert blocked["decision"] == "continue"
    assert "docs/adr/INDEX.md" in blocked["reason"]
    assert ".only" in blocked["reason"]
    assert "TODO" in blocked["reason"]

    # Non-NO_TOOL_CALL termination reasons never block
    canceled = hook_stop_sync.evaluate_stop_gate({"cwd": str(repo), "executionNum": 0, "terminationReason": "USER_CANCELED"}, suite_cfg=cfg)
    assert canceled["decision"] == "allow"

    # Loop breaker allows on 3rd attempt (executionNum >= 2)
    allowed = hook_stop_sync.evaluate_stop_gate({"cwd": str(repo), "executionNum": 2}, suite_cfg=cfg)
    assert allowed["decision"] == "allow"

    # Markdown files are exempt from diff scanner
    assert hook_stop_sync.scan_diff_hygiene("diff --git a/README.md b/README.md\n+++ b/README.md\n@@ -1 +1 @@\n+// TODO: doc note\n") == []


def test_compaction_watch_and_post_tool_redaction(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    tr = tmp_path / "transcript.jsonl"
    tr.write_text('{"type":"CHECKPOINT"}\n' + ("x" * (120 * 1024)) + "\n", encoding="utf-8")

    cfg = {"modules": {"guardrails": {"compaction_watch_enabled": True, "compaction_threshold_kb": 100, "compaction_cooldown_kb": 50}}}
    first = hook_compaction_watch.evaluate_compaction_watch({"conversationId": "c1", "transcriptPath": str(tr)}, cfg=cfg)
    assert "injectSteps" in first
    # Second call within cooldown returns empty
    second = hook_compaction_watch.evaluate_compaction_watch({"conversationId": "c1", "transcriptPath": str(tr)}, cfg=cfg)
    assert second == {}
    # Subagent skipped
    assert hook_compaction_watch.evaluate_compaction_watch({"isSubagent": True, "transcriptPath": str(tr)}, cfg=cfg) == {}

    fake_gh_tok = "ghp_" + ("0" * 24)
    redacted = hook_post_tool_audit.redact_command(f"curl -H 'Authorization: Bearer secret123456' --token={fake_gh_tok}")
    assert "secret123456" not in redacted
    assert fake_gh_tok not in redacted


def test_session_start_surfaces_workspace_project_and_backlog(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path / "data"))
    repo = tmp_path / "ws"
    repo.mkdir()
    (repo / "pyproject.toml").write_text("[project]\nname='demo'\n", encoding="utf-8")
    workspace_state.prepare_workspace_plan(repo, slice_id="s1", goal="Build feature", plan_markdown="# Plan")
    project_state.init_project_setup(repo, brief_mode="local", brief_content="# Brief")
    project_state.add_backlog_item(repo, "Deferred follow-up")
    (repo / "pyproject.toml").write_text("[project]\nname='demo'\nversion='2.0'\n", encoding="utf-8")

    notices = "\n".join(hook_session_start.build_session_notices({"workspacePaths": [str(repo)]}))
    assert "[ACTIVE PLAN] slice=s1" in notices
    assert "[PROJECT BRIEF STALE] 1 key file(s)" in notices
    assert "[LOCAL PROJECT BRIEF]" in notices
    assert "[LOCAL BACKLOG] 1 open item(s)" in notices


def test_post_tool_audit_test_detection_strict() -> None:
    assert hook_post_tool_audit.is_test_command("pytest -q tests/") is True
    assert hook_post_tool_audit.is_test_command("cd /repo && tkr ruff check src") is True
    assert hook_post_tool_audit.is_test_command("echo '=== PYTEST ==='") is False
    assert hook_post_tool_audit.is_test_command("ls -la node_modules/.bin/vitest") is False
    assert hook_post_tool_audit.is_test_command("grep -rn 'ruff check' src/") is False


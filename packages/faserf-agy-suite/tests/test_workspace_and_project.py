"""Unit tests for ephemeral .faserf-swarm/ workspace state, project briefs, backlog & worktrees."""

from __future__ import annotations

import subprocess
import sys
from pathlib import Path

import pytest

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import project_state  # noqa: E402
import workspace_state  # noqa: E402
import worktree_manager  # noqa: E402


def _init_git_repo(repo: Path) -> None:
    repo.mkdir(parents=True, exist_ok=True)
    subprocess.run(["git", "init"], cwd=str(repo), check=True, capture_output=True)
    (repo / "README.md").write_text("# Demo\n", encoding="utf-8")
    subprocess.run(["git", "add", "README.md"], cwd=str(repo), check=True, capture_output=True)
    subprocess.run(
        ["git", "-c", "user.name=Test", "-c", "user.email=t@example.com", "commit", "-m", "init"],
        cwd=str(repo),
        check=True,
        capture_output=True,
    )


def test_workspace_prepare_status_transition_and_archive(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    _init_git_repo(repo)

    prep = workspace_state.prepare_workspace_plan(
        repo,
        slice_id="slice-auth",
        goal="Add OAuth check",
        plan_markdown="# Plan\n- Step 1",
        archetype="build",
        mode="fswarm",
        briefs={"t1": "Implement OAuth check"},
        adr_flags=["ADR-001"],
    )
    assert prep["ok"] is True
    assert (repo / ".faserf-swarm" / ".gitignore").read_text(encoding="utf-8") == "*\n"
    assert (repo / ".faserf-swarm" / "active" / "briefs" / "t1.md").is_file()

    st = workspace_state.get_workspace_status(repo)
    assert st["active"] is True
    assert st["manifest"]["status"] == "prepared"

    tr = workspace_state.set_workspace_status(repo, "in_progress")
    assert tr["manifest"]["status"] == "in_progress"

    arch = workspace_state.archive_workspace_plan(repo, reason="completed")
    assert arch["ok"] is True
    assert Path(arch["archived_to"]).is_dir()
    assert workspace_state.get_workspace_status(repo)["active"] is False


def test_workspace_refuses_tracked_state_and_symlinks(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    _init_git_repo(repo)

    ws = repo / ".faserf-swarm"
    ws.mkdir()
    (ws / "leaked.json").write_text("{}\n", encoding="utf-8")
    subprocess.run(["git", "add", "-f", ".faserf-swarm/leaked.json"], cwd=str(repo), check=True, capture_output=True)

    st = workspace_state.get_workspace_status(repo)
    assert st["refused"] is True
    with pytest.raises(ValueError, match="git tracks files"):
        workspace_state.prepare_workspace_plan(repo, slice_id="x", goal="g", plan_markdown="p")


def test_project_setup_fingerprint_staleness_and_backlog(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    _init_git_repo(repo)
    (repo / "package.json").write_text('{"name":"demo"}\n', encoding="utf-8")

    init = project_state.init_project_setup(repo, brief_mode="committed", brief_content="# Project Brief\nUse pnpm.")
    assert init["ok"] is True
    assert "node" in init["project"]["stack"]
    assert (repo / ".agents" / "rules" / "project-brief.md").is_file()

    st0 = project_state.get_project_status(repo)
    assert st0["stale_count"] == 0

    (repo / "package.json").write_text('{"name":"demo","version":"1.2.0"}\n', encoding="utf-8")
    st1 = project_state.get_project_status(repo)
    assert st1["stale_count"] == 1
    assert "package.json" in st1["stale_files"]

    project_state.mark_project_fresh(repo)
    assert project_state.get_project_status(repo)["stale_count"] == 0

    added = project_state.add_backlog_item(repo, "Add e2e test", priority="P1")
    assert added["item"]["id"] == "BL-001"
    assert len(project_state.list_backlog(repo)) == 1
    assert project_state.close_backlog_item(repo, "BL-001")["ok"] is True
    assert len(project_state.list_backlog(repo)) == 0


def test_worktree_create_diff_apply_and_remove(tmp_path: Path) -> None:
    repo = tmp_path / "repo"
    _init_git_repo(repo)

    created = worktree_manager.create_worktree(repo, "worker-a")
    assert created["ok"] is True
    wt_path = Path(created["path"])
    (wt_path / "README.md").write_text("# Demo\nUpdated by worker\n", encoding="utf-8")
    (wt_path / "new_file.txt").write_text("hello\n", encoding="utf-8")

    listed = worktree_manager.list_worktrees(repo)
    assert len(listed) == 1 and listed[0]["worker_id"] == "worker-a"

    diff = worktree_manager.diff_worktree(repo, "worker-a")
    assert diff["ok"] is True
    assert "Updated by worker" in diff["diff"]
    assert "new_file.txt" in diff["untracked"]

    applied = worktree_manager.apply_worktree_diff(repo, "worker-a")
    assert applied["ok"] is True
    assert "Updated by worker" in (repo / "README.md").read_text(encoding="utf-8")
    assert (repo / "new_file.txt").read_text(encoding="utf-8") == "hello\n"

    removed = worktree_manager.remove_worktree(repo, "worker-a", force=True)
    assert removed["ok"] is True
    assert removed["removed"] is True
    assert not wt_path.exists()

"""CLI handlers for workspace, project, worktree, lens-review, observer & update subcommands."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any

from native_swarm_observer import build_mission_control_snapshot
from project_state import (
    add_backlog_item,
    close_backlog_item,
    get_project_status,
    init_project_setup,
    list_backlog,
    mark_project_fresh,
)
from review_runners import run_acceptance_review, run_blind_review, run_plan_review
from review_state import list_review_runs, request_cancel_review_run
from session_recap import build_session_recap
from update_check import check_for_updates, set_update_alerts
from workspace_state import (
    archive_workspace_plan,
    get_workspace_status,
    prepare_workspace_plan,
    set_workspace_status,
)
from worktree_manager import (
    apply_worktree_diff,
    create_worktree,
    diff_worktree,
    list_worktrees,
    remove_worktree,
)


def _out(data: Any) -> int:
    print(json.dumps(data, indent=2, ensure_ascii=False))
    if isinstance(data, dict) and data.get("ok") is False:
        return 1
    return 0


def handle_workflow_cli(args: Any) -> int | None:
    """Handle v1.6 workflow CLI commands; return None if command is not handled here."""
    cmd = str(getattr(args, "cmd", ""))
    if cmd == "workspace":
        if args.action == "status":
            return _out(get_workspace_status(args.cwd))
        if args.action == "prepare":
            plan_txt = Path(args.plan_file).read_text(encoding="utf-8") if args.plan_file else (args.plan_text or "")
            briefs = json.loads(args.briefs_json) if args.briefs_json else None
            return _out(
                prepare_workspace_plan(
                    args.cwd,
                    slice_id=args.slice_id,
                    goal=args.goal,
                    plan_markdown=plan_txt,
                    archetype=args.archetype,
                    mode=args.mode,
                    briefs=briefs,
                )
            )
        if args.action == "set-status":
            return _out(set_workspace_status(args.cwd, args.status))
        if args.action == "archive":
            return _out(archive_workspace_plan(args.cwd, reason=args.reason))

    if cmd == "project":
        if args.action == "status":
            return _out(get_project_status(args.cwd))
        if args.action == "init":
            brief = Path(args.brief_file).read_text(encoding="utf-8") if args.brief_file else ""
            return _out(init_project_setup(args.cwd, brief_mode=args.brief_mode, brief_content=brief))
        if args.action == "mark-fresh":
            return _out(mark_project_fresh(args.cwd))
        if args.action == "backlog-list":
            return _out({"ok": True, "items": list_backlog(args.cwd, include_done=args.all)})
        if args.action == "backlog-add":
            return _out(add_backlog_item(args.cwd, args.title, priority=args.priority, notes=args.notes))
        if args.action == "backlog-done":
            return _out(close_backlog_item(args.cwd, args.item_id))

    if cmd == "worktree":
        if args.action == "list":
            return _out({"ok": True, "worktrees": list_worktrees(args.cwd)})
        if args.action == "create":
            return _out(create_worktree(args.cwd, args.worker_id, base_ref=args.base))
        if args.action == "diff":
            return _out(diff_worktree(args.cwd, args.worker_id))
        if args.action == "apply":
            return _out(apply_worktree_diff(args.cwd, args.worker_id, dry_run=args.dry_run))
        if args.action == "remove":
            return _out(remove_worktree(args.cwd, args.worker_id, force=args.force))

    if cmd == "lens-review":
        if args.action == "runs":
            return _out({"ok": True, "runs": list_review_runs()})
        if args.action == "cancel":
            return _out(request_cancel_review_run(args.run_id))
        if args.action == "plan":
            txt = Path(args.plan_file).read_text(encoding="utf-8") if args.plan_file else sys.stdin.read()
            return _out(run_plan_review(args.cwd, txt, dry_run=args.dry_run))
        if args.action == "blind":
            return _out(
                run_blind_review(
                    args.cwd,
                    base=args.base,
                    execution_context=args.execution_context,
                    start_index=args.start_index,
                    dry_run=args.dry_run,
                )
            )
        if args.action == "acceptance":
            txt = Path(args.plan_file).read_text(encoding="utf-8") if args.plan_file else ""
            checks = None
            if args.checks_file:
                raw_checks = json.loads(Path(args.checks_file).read_text(encoding="utf-8"))
                checks = raw_checks.get("checks") if isinstance(raw_checks, dict) else raw_checks
            return _out(
                run_acceptance_review(
                    args.cwd,
                    plan_text=txt,
                    base=args.base,
                    checks=checks,
                    execution_context=args.execution_context,
                    start_index=args.start_index,
                    dry_run=args.dry_run,
                )
            )

    if cmd == "observer":
        return _out(build_mission_control_snapshot(args.cwd))

    if cmd == "recap":
        return _out(build_session_recap(args.cwd))

    if cmd == "update":
        if args.action == "enable":
            return _out(set_update_alerts(True))
        if args.action == "disable":
            return _out(set_update_alerts(False))
        if args.action == "skip":
            return _out(set_update_alerts(True, skip_version=args.version))
        return _out(check_for_updates(force=(args.action == "check")))

    return None

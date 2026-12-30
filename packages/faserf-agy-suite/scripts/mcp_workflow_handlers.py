"""MCP tool handlers for v1.6 workflow, 3-lens reviews, worktrees, mission control & updates."""

from __future__ import annotations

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


def _ok_resp(text: str, data: dict[str, Any]) -> dict[str, Any]:
    return {"content": [{"type": "text", "text": text}], "structuredContent": data}


def handle_workflow_mcp_tool(name: str, args: dict[str, Any]) -> dict[str, Any] | None:
    """Dispatch v1.6 workflow MCP tools; return None if `name` is not handled here."""
    cwd = str(args.get("cwd") or ".")

    if name == "suite_workspace_status":
        res = get_workspace_status(cwd)
        return _ok_resp(f"Workspace active={res.get('active')}", res)
    if name == "suite_workspace_prepare":
        res = prepare_workspace_plan(
            cwd,
            slice_id=str(args["slice_id"]),
            goal=str(args["goal"]),
            plan_markdown=str(args.get("plan_markdown") or ""),
            archetype=str(args.get("archetype") or "build"),
            mode=str(args.get("mode") or "fswarm"),
            briefs=args.get("briefs") if isinstance(args.get("briefs"), dict) else None,
            adr_flags=args.get("adr_flags") if isinstance(args.get("adr_flags"), list) else None,
            bdr_flags=args.get("bdr_flags") if isinstance(args.get("bdr_flags"), list) else None,
        )
        return _ok_resp(f"Prepared active slice {args['slice_id']}", res)
    if name == "suite_workspace_set_status":
        res = set_workspace_status(cwd, str(args["status"]))
        return _ok_resp(f"Workspace status -> {args['status']}", res)
    if name == "suite_workspace_archive":
        res = archive_workspace_plan(cwd, reason=str(args.get("reason") or "completed"))
        return _ok_resp(f"Archived workspace plan: ok={res.get('ok')}", res)

    if name == "suite_project_status":
        res = get_project_status(cwd)
        return _ok_resp(f"Project configured={res.get('configured')}, stale={res.get('stale_count', 0)}, backlog={res.get('open_backlog', 0)}", res)
    if name == "suite_project_init":
        res = init_project_setup(
            cwd,
            brief_mode=str(args.get("brief_mode") or "committed"),
            brief_content=str(args.get("brief_content") or ""),
            trackers=args.get("trackers") if isinstance(args.get("trackers"), list) else None,
        )
        return _ok_resp(f"Project setup saved (stack={res['project']['stack']})", res)
    if name == "suite_project_mark_fresh":
        res = mark_project_fresh(cwd)
        return _ok_resp(f"Project fingerprint refreshed ({res['tracked_files']} files)", res)
    if name == "suite_backlog_manage":
        action = str(args.get("action") or "list").lower()
        if action == "add":
            res = add_backlog_item(cwd, str(args["title"]), priority=str(args.get("priority") or "P2"), notes=str(args.get("notes") or ""))
            return _ok_resp(f"Added backlog item {res['item']['id']}", res)
        if action == "done":
            res = close_backlog_item(cwd, str(args["item_id"]))
            return _ok_resp(f"Closed backlog item {args.get('item_id')}: ok={res.get('ok')}", res)
        items = list_backlog(cwd, include_done=bool(args.get("include_done", False)))
        return _ok_resp(f"Backlog items: {len(items)}", {"ok": True, "items": items})

    if name == "suite_worktree_manage":
        action = str(args.get("action") or "list").lower()
        wid = str(args.get("worker_id") or "").strip()
        if action in ("create", "diff", "apply", "remove") and not wid:
            return _ok_resp(f"Worktree {action}: missing worker_id", {"ok": False, "error": "Missing required argument: worker_id"})
        try:
            if action == "create":
                res = create_worktree(cwd, wid, base_ref=str(args.get("base_ref") or "HEAD"))
            elif action == "diff":
                res = diff_worktree(cwd, wid)
            elif action == "apply":
                res = apply_worktree_diff(cwd, wid, dry_run=bool(args.get("dry_run", False)))
            elif action == "remove":
                res = remove_worktree(cwd, wid, force=bool(args.get("force", False)))
            else:
                res = {"ok": True, "worktrees": list_worktrees(cwd)}
        except ValueError as exc:
            return _ok_resp(f"Worktree {action}: invalid argument", {"ok": False, "error": str(exc)})
        return _ok_resp(f"Worktree {action}: ok={res.get('ok')}", res)

    if name == "suite_lens_review":
        lens = str(args.get("lens") or "blind").lower()
        dry = bool(args.get("dry_run", False))
        ctx = str(args.get("execution_context") or "standalone")
        start_idx = int(args.get("start_index") or 0)
        if lens == "plan":
            res = run_plan_review(cwd, str(args.get("plan_text") or ""), dry_run=dry)
        elif lens == "acceptance":
            checks = args.get("checks") if isinstance(args.get("checks"), list) else None
            res = run_acceptance_review(
                cwd,
                plan_text=str(args.get("plan_text") or ""),
                base=str(args.get("base") or ""),
                checks=checks,
                execution_context=ctx,
                start_index=start_idx,
                dry_run=dry,
            )
        else:
            res = run_blind_review(
                cwd,
                base=str(args.get("base") or ""),
                execution_context=ctx,
                start_index=start_idx,
                dry_run=dry,
            )
        return _ok_resp(f"3-lens {lens} review: verdict={res.get('verdict') or res.get('swarm_handoff')}", res)

    if name == "suite_review_runs_list":
        runs = list_review_runs(limit=int(args.get("limit") or 15))
        return _ok_resp(f"Review runs: {len(runs)}", {"ok": True, "runs": runs})
    if name == "suite_review_run_cancel":
        res = request_cancel_review_run(str(args["run_id"]))
        return _ok_resp(f"Cancel review {args['run_id']}: ok={res.get('ok')}", res)

    if name == "suite_mission_control":
        snap = build_mission_control_snapshot(cwd)
        return _ok_resp(
            f"Mission control: {len(snap['members'])} member(s), {len(snap['posts'])} post(s), {len(snap['worktrees'])} worktree(s)",
            snap,
        )

    if name == "suite_session_recap":
        rec = build_session_recap(cwd)
        return _ok_resp(rec["recap"], rec)

    if name == "suite_update_check":
        action = str(args.get("action") or "status").lower()
        if action in ("enable", "disable"):
            res = set_update_alerts(action == "enable", skip_version=str(args.get("skip_version") or ""))
        else:
            res = check_for_updates(force=(action == "check"))
        return _ok_resp(f"Update check ({action}): available={res.get('update_available', False)}", res)

    if name == "suite_swarm_review_fleet":
        from swarm_review_fleet import (
            load_ledger,
            plan_fleet_review,
            render_ledger_markdown,
        )
        action = str(args.get("action") or "plan").lower()
        if action in ("status", "render"):
            ledger = load_ledger(str(args.get("ledger_path") or "ha-integrations-audit-ledger.json"))
            text = render_ledger_markdown(ledger) if action == "render" else f"Ledger repos: {len(ledger.get('repos') or {})}"
            return _ok_resp(text, ledger)
        res = plan_fleet_review(
            str(args.get("manifest") or "fleet.yml"),
            str(args.get("repos_root") or ".."),
            archetype=str(args.get("archetype") or "ha-integration"),
            include_forks=bool(args.get("include_forks", False)),
            wave_size=int(args.get("wave_size") or 5),
        )
        return _ok_resp(f"Fleet review plan: {res['total_repos']} repos in {len(res['waves'])} waves", res)

    if name == "suite_logs_audit":
        from log_audit import format_log_audit_markdown, run_log_audit

        rep = run_log_audit(
            area=str(args.get("area") or "") or None,
            hosts=str(args.get("hosts") or "") or None,
            mode=str(args.get("mode") or ""),
            window_hours=int(args["window_hours"]) if args.get("window_hours") is not None else None,
            max_lines=int(args["max_lines"]) if args.get("max_lines") is not None else None,
            dry_run=bool(args.get("dry_run", False)),
        )
        return _ok_resp(format_log_audit_markdown(rep), rep)

    return None

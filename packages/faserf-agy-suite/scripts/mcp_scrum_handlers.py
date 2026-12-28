"""MCP tool definitions & handlers for faserf-agy-suite Scrum Swarm Board bridge."""

from __future__ import annotations

from typing import Any

import scrum_bridge as _sb

SCRUM_MCP_TOOLS: list[dict[str, Any]] = [
    {
        "name": "suite_scrum_list",
        "description": "List AGY Headless Scrum Swarm Board tasks, executor routing, comments, and GitHub sync status.",
        "inputSchema": {"type": "object", "properties": {"node": {"type": "string"}}},
    },
    {
        "name": "suite_scrum_create",
        "description": "Create or deduplicate-update a Scrum task on AGY Headless.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "title": {"type": "string"},
                "prompt": {"type": "string"},
                "repo_path": {"type": "string"},
                "priority": {"type": "string"},
                "executor": {"type": "string", "enum": ["auto", "agy", "paseo"]},
                "dedup_key": {"type": "string"},
                "node": {"type": "string"},
            },
            "required": ["prompt"],
        },
    },
    {
        "name": "suite_scrum_claim",
        "description": "Claim a Scrum task and emit an external Swarm Handoff comment.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "agent_id": {"type": "string"},
                "branch_name": {"type": "string"},
                "node": {"type": "string"},
            },
            "required": ["task_id"],
        },
    },
    {
        "name": "suite_scrum_comment",
        "description": "Post an internal (local-only) or external (GitHub-synced) comment on a Scrum task.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "body": {"type": "string"},
                "visibility": {"type": "string", "enum": ["internal", "external"], "default": "internal"},
                "kind": {"type": "string", "default": "note"},
                "node": {"type": "string"},
            },
            "required": ["task_id", "body"],
        },
    },
    {
        "name": "suite_scrum_handoff",
        "description": "Post a structured Swarm Handoff update with canonical scr_ task ID.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "summary": {"type": "string"},
                "next_action": {"type": "string"},
                "blockers": {"type": "string"},
                "visibility": {"type": "string", "enum": ["internal", "external"], "default": "external"},
                "node": {"type": "string"},
            },
            "required": ["task_id", "summary"],
        },
    },
    {
        "name": "suite_scrum_complete",
        "description": "Complete or move a Scrum task to in_review with optional PR link.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "status": {"type": "string", "enum": ["in_review", "done", "failed"], "default": "done"},
                "branch_name": {"type": "string"},
                "pr_url": {"type": "string"},
                "summary": {"type": "string"},
                "node": {"type": "string"},
            },
            "required": ["task_id"],
        },
    },
    {
        "name": "suite_scrum_sync_backlog",
        "description": "Sync local .faserf-swarm/backlog.json entries with AGY Headless Scrum.",
        "inputSchema": {"type": "object", "properties": {"cwd": {"type": "string"}, "node": {"type": "string"}}},
    },
    {
        "name": "suite_scrum_github_sync",
        "description": "Trigger bidirectional GitHub Projects v2 sync on AGY Headless Scrum.",
        "inputSchema": {"type": "object", "properties": {"node": {"type": "string"}}},
    },
    {
        "name": "suite_scrum_propose_epic",
        "description": "Create or update a planned complex-epic proposal with design spec and sanity score on Scrum Board.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "title": {"type": "string"},
                "prompt": {"type": "string"},
                "repo_full_name": {"type": "string"},
                "repo_path": {"type": "string"},
                "sanity_score": {"type": "number"},
                "design_spec_md": {"type": "string"},
                "autopilot_session_id": {"type": "string"},
                "node": {"type": "string"},
            },
            "required": ["title", "prompt"],
        },
    },
    {
        "name": "suite_scrum_approve_proposal",
        "description": "Approve a planned Scrum proposal/epic into the queued execution lane.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "task_id": {"type": "string"},
                "reviewer": {"type": "string"},
                "note": {"type": "string"},
                "dispatch": {"type": "boolean"},
                "node": {"type": "string"},
            },
            "required": ["task_id"],
        },
    },
]


def handle_scrum_mcp_tool(name: str, args: dict[str, Any]) -> dict[str, Any] | None:
    """Dispatch suite_scrum_* MCP tools; return None if unhandled."""
    node = args.get("node")
    if name == "suite_scrum_list":
        return _sb.scrum_list(node=node)
    if name == "suite_scrum_create":
        payload = {k: v for k, v in args.items() if k != "node" and v is not None}
        payload.setdefault("title", str(args.get("prompt") or "")[:80])
        return _sb.scrum_create(payload, node=node)
    if name == "suite_scrum_claim":
        return _sb.scrum_claim(str(args["task_id"]), str(args.get("agent_id") or "suite"), branch_name=str(args.get("branch_name") or ""), node=node)
    if name == "suite_scrum_comment":
        return _sb.scrum_comment(str(args["task_id"]), str(args["body"]), visibility=str(args.get("visibility") or "internal"), kind=str(args.get("kind") or "note"), node=node)
    if name == "suite_scrum_handoff":
        return _sb.scrum_handoff(str(args["task_id"]), str(args["summary"]), next_action=str(args.get("next_action") or ""), blockers=str(args.get("blockers") or ""), visibility=str(args.get("visibility") or "external"), node=node)
    if name == "suite_scrum_complete":
        return _sb.scrum_complete(str(args["task_id"]), pr_url=str(args.get("pr_url") or ""), branch_name=str(args.get("branch_name") or ""), summary=str(args.get("summary") or ""), status=str(args.get("status") or "done"), node=node)
    if name == "suite_scrum_sync_backlog":
        return _sb.scrum_sync_local_backlog(str(args.get("cwd") or "."), node=node)
    if name == "suite_scrum_github_sync":
        return _sb.scrum_github_sync(node=node)
    if name == "suite_scrum_propose_epic":
        return _sb.scrum_propose_epic(
            str(args["title"]), str(args["prompt"]),
            repo_full_name=str(args.get("repo_full_name") or ""),
            repo_path=str(args.get("repo_path") or ""),
            sanity_score=float(args.get("sanity_score") or 0.80),
            design_spec_md=str(args.get("design_spec_md") or ""),
            autopilot_session_id=str(args.get("autopilot_session_id") or ""),
            node=node,
        )
    if name == "suite_scrum_approve_proposal":
        return _sb.scrum_approve_proposal(
            str(args["task_id"]),
            reviewer=str(args.get("reviewer") or "user"),
            note=str(args.get("note") or ""),
            dispatch=bool(args.get("dispatch", True)),
            node=node,
        )
    return None

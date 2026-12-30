"""MCP tool definitions & handlers for /autopilot and /quota-burn."""

from __future__ import annotations

from typing import Any

from autopilot_compact import compact_conversation_when_idle, spawn_idle_compact
from autopilot_engine import (
    complete_autopilot_wave,
    get_autopilot_status,
    next_autopilot_wave,
    start_autopilot,
    stop_autopilot,
)

AUTOPILOT_MCP_TOOLS: list[dict[str, Any]] = [
    {
        "name": "suite_autopilot_start",
        "description": "Start a multi-hour zero-question /autopilot or /quota-burn session with Infisical bootstrap, Ultra quota pacing, and pgvector recall.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "cwd": {"type": "string"},
                "args": {"type": "string"},
                "conversation_id": {"type": "string"},
                "dry_run": {"type": "boolean"},
            },
        },
    },
    {
        "name": "suite_autopilot_next",
        "description": "Select, sanity-gate, and return the next /autopilot wave (enforcing circuit breaker & Ultra last-% quota band).",
        "inputSchema": {"type": "object", "properties": {"cwd": {"type": "string"}, "conversation_id": {"type": "string"}}},
    },
    {
        "name": "suite_autopilot_complete_wave",
        "description": "Finalize an /autopilot wave (safe dev deploy, PR auto-merge / proposal sync, rollback on fail, pgvector lesson upsert).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "cwd": {"type": "string"},
                "conversation_id": {"type": "string"},
                "outcome": {"type": "string", "enum": ["completed", "failed", "skipped"]},
                "title": {"type": "string"},
                "domain": {"type": "string"},
                "summary": {"type": "string"},
                "lesson": {"type": "string"},
                "issue_key": {"type": "string"},
                "pr_number": {"type": "integer"},
                "lens_verdict": {"type": "string"},
                "design_spec_md": {"type": "string"},
                "touched_files": {"type": "array", "items": {"type": "string"}},
                "untracked_files": {"type": "array", "items": {"type": "string"}},
                "pinned": {"type": "boolean"},
                "input_tokens": {"type": "integer"},
                "output_tokens": {"type": "integer"},
                "saved_tokens": {"type": "integer"},
                "quota_delta_pct": {"type": "number"},
                "error_msg": {"type": "string"},
                "problem_type": {"type": "string"},
                "backend": {"type": "string"},
            },
        },
    },
    {
        "name": "suite_autopilot_status",
        "description": "Return active /autopilot session state, elapsed/remaining minutes, quota band, stats summary, and recent wave history.",
        "inputSchema": {"type": "object", "properties": {"cwd": {"type": "string"}, "conversation_id": {"type": "string"}, "verbose": {"type": "boolean"}}},
    },
    {
        "name": "suite_autopilot_stats",
        "description": "Return unified /autopilot efficiency, wave outcomes, sanity checks, errors, token usage/savings & quota burn stats.",
        "inputSchema": {
            "type": "object",
            "properties": {
                "range": {"type": "string", "enum": ["1h", "24h", "7d", "30d", "all"]},
                "repo": {"type": "string"},
            },
        },
    },
    {
        "name": "suite_autopilot_stop",
        "description": "Stop active /autopilot session, finalize QuotaNap handoff, and send Telegram summary.",
        "inputSchema": {"type": "object", "properties": {"cwd": {"type": "string"}, "conversation_id": {"type": "string"}, "reason": {"type": "string"}, "force": {"type": "boolean"}, "verbose": {"type": "boolean"}}},
    },
    {
        "name": "suite_autopilot_compact",
        "description": "Run or schedule autonomous idle compaction for an agy-headless conversation (optional autopilot resume).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "conv_id": {"type": "string"},
                "cwd": {"type": "string"},
                "preserve_text": {"type": "string"},
                "resume_autopilot": {"type": "boolean"},
                "detach": {"type": "boolean"},
                "dry_run": {"type": "boolean"},
            },
            "required": ["conv_id"],
        },
    },
]


def handle_autopilot_mcp_tool(name: str, args: dict[str, Any]) -> dict[str, Any] | None:
    """Dispatch suite_autopilot_* MCP tools; return None if unhandled."""
    cwd = str(args.get("cwd") or ".")
    conv_id = str(args.get("conversation_id") or "").strip()
    if name == "suite_autopilot_start":
        return start_autopilot(cwd, str(args.get("args") or ""), conversation_id=conv_id, dry_run=bool(args.get("dry_run", False)))
    if name == "suite_autopilot_next":
        return next_autopilot_wave(cwd, conversation_id=conv_id)
    if name == "suite_autopilot_complete_wave":
        return complete_autopilot_wave(cwd, args, conversation_id=conv_id)
    if name == "suite_autopilot_status":
        return get_autopilot_status(cwd, verbose=bool(args.get("verbose", False)), conversation_id=conv_id)
    if name == "suite_autopilot_stats":
        from stats_engine import compute_stats

        return compute_stats(time_range=str(args.get("range") or "24h"), view="autopilot", category="autopilot", repo=str(args.get("repo") or ""), include_external=False)
    if name == "suite_autopilot_stop":
        return stop_autopilot(cwd, reason=str(args.get("reason") or "user_stopped"), force=bool(args.get("force", False)), verbose=bool(args.get("verbose", False)), conversation_id=conv_id)
    if name == "suite_autopilot_compact":
        cid = str(args.get("conv_id") or "").strip()
        if not cid:
            return {"ok": False, "error": "missing_conv_id"}
        dry_run = bool(args.get("dry_run", False))
        if args.get("detach", True) and not dry_run:
            return spawn_idle_compact(cid, preserve_text=str(args.get("preserve_text") or ""), resume_autopilot=bool(args.get("resume_autopilot", False)), cwd=cwd)
        return compact_conversation_when_idle(cid, preserve_text=str(args.get("preserve_text") or ""), resume_autopilot=bool(args.get("resume_autopilot", False)), cwd=cwd, wait_timeout_s=0 if dry_run else 180, dry_run=dry_run)
    return None

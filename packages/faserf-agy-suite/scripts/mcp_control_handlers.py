"""MCP tool handlers for unified quota, AGY actions, approvals & Telegram cards."""

from __future__ import annotations

import json
from typing import Any

from aegisbot_bridge import send_card
from agy_node_client import (
    all_nodes_status,
    quotanap_action,
    respond_permission,
    resume_session,
    rotate_account,
    run_prompt,
    stop_node,
    switch_account,
    wake_node,
)
from hermes_tools import dispatch_approval_resolution
from unified_approvals import ApprovalLedger
from unified_quota import collect_quota_overview

CONTROL_TOOL_NAMES: frozenset[str] = frozenset({
    "suite_quota_overview",
    "suite_agy_action",
    "suite_approvals_list",
    "suite_approvals_resolve",
    "suite_telegram_notify",
})


def handle_control_mcp_tool(name: str, args: dict[str, Any]) -> dict[str, Any] | None:
    """Dispatch control MCP tool calls; return None if not owned by this handler."""
    if name not in CONTROL_TOOL_NAMES:
        return None
    if name == "suite_quota_overview":
        res = collect_quota_overview()
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res}
    if name == "suite_agy_action":
        action = str(args["action"]).strip().lower()
        node = str(args.get("node") or "").strip() or None
        if action == "status":
            res = {"ok": True, "nodes": all_nodes_status()}
        elif action == "rotate":
            res = rotate_account(node)
        elif action == "switch":
            res = switch_account(node, str(args.get("email") or ""))
        elif action == "resume":
            res = resume_session(node)
        elif action == "wake" and node:
            res = wake_node(node)
        elif action == "stop" and node:
            res = stop_node(node)
        elif action == "run":
            res = run_prompt(node, str(args.get("prompt") or ""))
        elif action == "quotanap":
            res = quotanap_action(node, str(args.get("subaction") or "status"))
        elif action == "respond_permission":
            res = respond_permission(node, str(args.get("request_id") or ""), str(args.get("decision") or "deny"), answer=args.get("answer"))
        else:
            return {"content": [{"type": "text", "text": f"Unsupported action: {action}"}], "isError": True}
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res, "isError": not res.get("ok", True)}
    if name == "suite_approvals_list":
        ledger = ApprovalLedger()
        try:
            items = ledger.list_pending(source=str(args.get("source") or "").strip() or None)
        finally:
            ledger.close()
        res = {"ok": True, "approvals": items}
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res}
    if name == "suite_approvals_resolve":
        ledger = ApprovalLedger()
        try:
            aid = str(args["approval_id"])
            item = ledger.get(aid)
            if not item:
                return {"content": [{"type": "text", "text": f"Approval {aid} not found"}], "isError": True}
            decision = str(args["decision"]).strip().lower()
            reply = str(args.get("reply_text") or "")
            dispatch = dispatch_approval_resolution(item, decision, reply_text=reply)
            resolved = ledger.resolve(aid, decision, str(args.get("actor") or "mcp_cli"), reply_text=reply)
        finally:
            ledger.close()
        res = {"ok": resolved is not None, "approval": resolved, "dispatch": dispatch}
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res}
    if name == "suite_telegram_notify":
        res = send_card(
            str(args.get("title") or "AGY Suite"),
            str(args["message"]),
            topic=str(args.get("topic") or ""),
            tag=str(args.get("tag") or ""),
            expandable_details=str(args.get("expandable_details") or ""),
        )
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res, "isError": not res.get("ok")}
    return None

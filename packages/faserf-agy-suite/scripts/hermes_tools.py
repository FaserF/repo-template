"""18 native Hermes LLM tools registered under toolset `agy_suite`."""

from __future__ import annotations

import json
from collections.abc import Callable
from typing import Any

from agy_node_client import (
    all_nodes_status,
    get_status,
    list_permissions,
    list_sessions,
    quotanap_action,
    respond_permission,
    rotate_account,
    run_prompt,
    stop_node,
    wake_node,
)
from fleet_client import fleet_status
from fswarm_orchestrator import dispatch_fswarm
from paseo_client import (
    paseo_list,
    paseo_respond_permission,
    paseo_send_prompt,
    paseo_spawn,
    paseo_stop,
)
from unified_approvals import ApprovalLedger
from unified_quota import collect_quota_overview, set_relay_mode


def _dumps(data: Any) -> str:
    return json.dumps(data, ensure_ascii=False, indent=2)


def _obj_schema(props: dict[str, Any], required: list[str] | None = None) -> dict[str, Any]:
    schema: dict[str, Any] = {"type": "object", "properties": props}
    if required:
        schema["required"] = required
    return schema


def build_tool_specs(ledger: ApprovalLedger) -> list[dict[str, Any]]:
    """Return 18 tool registration specs for `ctx.register_tool`."""

    def _agy_status(args: dict[str, Any], **_: Any) -> str:
        node = str(args.get("node") or "").strip() or None
        return _dumps(get_status(node) if node else {"nodes": all_nodes_status()})

    def _agy_sessions(args: dict[str, Any], **_: Any) -> str:
        return _dumps(list_sessions(str(args.get("node") or "").strip() or None))

    def _agy_send_prompt(args: dict[str, Any], **_: Any) -> str:
        return _dumps(
            run_prompt(
                str(args.get("node") or "").strip() or None,
                str(args["prompt"]),
                session_id=str(args.get("session_id") or "").strip() or None,
            )
        )

    def _agy_respond_permission(args: dict[str, Any], **_: Any) -> str:
        return _dumps(
            respond_permission(
                str(args.get("node") or "").strip() or None,
                str(args["request_id"]),
                str(args["decision"]),
                answer=args.get("answer"),
            )
        )

    def _agy_rotate_account(args: dict[str, Any], **_: Any) -> str:
        return _dumps(rotate_account(str(args.get("node") or "").strip() or None))

    def _agy_quotanap(args: dict[str, Any], **_: Any) -> str:
        return _dumps(quotanap_action(str(args.get("node") or "").strip() or None, str(args.get("action") or "status")))

    def _agy_wake_or_stop(args: dict[str, Any], **_: Any) -> str:
        node = str(args["node"])
        act = str(args["action"]).strip().lower()
        return _dumps(wake_node(node) if act == "wake" else stop_node(node))

    def _paseo_list_agents(args: dict[str, Any], **_: Any) -> str:
        return _dumps(paseo_list())

    def _paseo_spawn_agent(args: dict[str, Any], **_: Any) -> str:
        return _dumps(paseo_spawn(str(args.get("repo") or ""), str(args["prompt"]), title=str(args.get("title") or "")))

    def _paseo_send_prompt(args: dict[str, Any], **_: Any) -> str:
        return _dumps(
            paseo_send_prompt(
                str(args["agent_id"]),
                str(args["prompt"]),
                active_turn_behavior=str(args.get("active_turn_behavior") or "queue"),
            )
        )

    def _paseo_respond_perm(args: dict[str, Any], **_: Any) -> str:
        return _dumps(
            paseo_respond_permission(
                str(args["agent_id"]),
                str(args["request_id"]),
                behavior=str(args["behavior"]),
                message=str(args.get("message") or ""),
            )
        )

    def _paseo_cancel(args: dict[str, Any], **_: Any) -> str:
        return _dumps(paseo_stop(str(args["agent_id"])))

    def _quota_overview(args: dict[str, Any], **_: Any) -> str:
        return _dumps(collect_quota_overview())

    def _quota_set_relay(args: dict[str, Any], **_: Any) -> str:
        return _dumps(set_relay_mode(str(args["mode"])))

    def _fleet_overview(args: dict[str, Any], **_: Any) -> str:
        return _dumps({
            "fleet": fleet_status(),
            "agy_nodes": all_nodes_status(),
            "pending_approvals": len(ledger.list_pending()),
        })

    def _fleet_dispatch(args: dict[str, Any], **_: Any) -> str:
        return _dumps(
            dispatch_fswarm(
                str(args["goal"]),
                repo=str(args.get("repo") or ""),
                dry_run=bool(args.get("dry_run", False)),
            )
        )

    def _approvals_list(args: dict[str, Any], **_: Any) -> str:
        src = str(args.get("source") or "").strip() or None
        return _dumps({"approvals": ledger.list_pending(source=src)})

    def _approvals_resolve(args: dict[str, Any], **_: Any) -> str:
        aid = str(args["approval_id"]).strip()
        decision = str(args["decision"]).strip().lower()
        reply_text = str(args.get("reply_text") or "")
        item = ledger.get(aid)
        if not item:
            return _dumps({"ok": False, "error": f"Approval {aid} not found"})
        dispatch_res = dispatch_approval_resolution(item, decision, reply_text=reply_text)
        resolved = ledger.resolve(aid, decision, str(args.get("actor") or "hermes_tool"), reply_text=reply_text)
        return _dumps({"ok": resolved is not None, "approval": resolved, "dispatch": dispatch_res})

    specs: list[dict[str, Any]] = [
        {"name": "agy_status", "description": "Get status of one or all Antigravity Headless nodes.", "emoji": "🤖", "schema": _obj_schema({"node": {"type": "string"}}), "handler": _agy_status},
        {"name": "agy_sessions", "description": "List sessions on an Antigravity Headless node.", "emoji": "🗂", "schema": _obj_schema({"node": {"type": "string"}}), "handler": _agy_sessions},
        {"name": "agy_send_prompt", "description": "Send a prompt to an Antigravity Headless node.", "emoji": "▶️", "schema": _obj_schema({"node": {"type": "string"}, "prompt": {"type": "string"}, "session_id": {"type": "string"}}, ["prompt"]), "handler": _agy_send_prompt},
        {"name": "agy_respond_permission", "description": "Approve, deny, or answer an AGY Headless permission or question.", "emoji": "🔐", "schema": _obj_schema({"node": {"type": "string"}, "request_id": {"type": "string"}, "decision": {"type": "string", "enum": ["allow", "deny", "reply"]}, "answer": {"type": "string"}}, ["request_id", "decision"]), "handler": _agy_respond_permission},
        {"name": "agy_rotate_account", "description": "Rotate an AGY Headless node to the best-quota account.", "emoji": "🔀", "schema": _obj_schema({"node": {"type": "string"}}), "handler": _agy_rotate_account},
        {"name": "agy_quotanap", "description": "Inspect or control QuotaNap on an AGY node.", "emoji": "😴", "schema": _obj_schema({"node": {"type": "string"}, "action": {"type": "string", "enum": ["status", "start", "stop", "pause", "resume", "check"]}}), "handler": _agy_quotanap},
        {"name": "agy_wake_or_stop", "description": "Wake or safely hibernate a configured AGY node (respects approval gates).", "emoji": "⚡", "schema": _obj_schema({"node": {"type": "string"}, "action": {"type": "string", "enum": ["wake", "stop"]}}, ["node", "action"]), "handler": _agy_wake_or_stop},
        {"name": "paseo_list_agents", "description": "List active Paseo coding agents.", "emoji": "💻", "schema": _obj_schema({}), "handler": _paseo_list_agents},
        {"name": "paseo_spawn_agent", "description": "Spawn a new Paseo coding agent.", "emoji": "🚀", "schema": _obj_schema({"repo": {"type": "string"}, "prompt": {"type": "string"}, "title": {"type": "string"}}, ["prompt"]), "handler": _paseo_spawn_agent},
        {"name": "paseo_send_prompt", "description": "Send a follow-up prompt to a Paseo agent.", "emoji": "💬", "schema": _obj_schema({"agent_id": {"type": "string"}, "prompt": {"type": "string"}, "active_turn_behavior": {"type": "string", "enum": ["interrupt", "steer", "queue"]}}, ["agent_id", "prompt"]), "handler": _paseo_send_prompt},
        {"name": "paseo_respond_permission", "description": "Allow or deny a pending Paseo agent permission request.", "emoji": "🛡️", "schema": _obj_schema({"agent_id": {"type": "string"}, "request_id": {"type": "string"}, "behavior": {"type": "string", "enum": ["allow", "deny"]}, "message": {"type": "string"}}, ["agent_id", "request_id", "behavior"]), "handler": _paseo_respond_perm},
        {"name": "paseo_cancel_agent", "description": "Cancel/stop a running Paseo agent.", "emoji": "🛑", "schema": _obj_schema({"agent_id": {"type": "string"}}, ["agent_id"]), "handler": _paseo_cancel},
        {"name": "quota_overview", "description": "Return unified AGY + OmniRoute + QuotaNap quota overview.", "emoji": "📊", "schema": _obj_schema({}), "handler": _quota_overview},
        {"name": "quota_set_relay", "description": "Set emergency relay fallback mode (off, omniroute, paseo, agx).", "emoji": "🔁", "schema": _obj_schema({"mode": {"type": "string", "enum": ["off", "omniroute", "paseo", "agx"]}}, ["mode"]), "handler": _quota_set_relay},
        {"name": "fleet_overview", "description": "Return combined Fleet, AGY nodes, and pending approvals overview.", "emoji": "🛰", "schema": _obj_schema({}), "handler": _fleet_overview},
        {"name": "fleet_dispatch_fswarm", "description": "Plan or dispatch a hybrid /fswarm task.", "emoji": "🐝", "schema": _obj_schema({"goal": {"type": "string"}, "repo": {"type": "string"}, "dry_run": {"type": "boolean"}}, ["goal"]), "handler": _fleet_dispatch},
        {"name": "approvals_list", "description": "List pending unified approvals across AGY, Paseo, Gaming PC, and Guardian.", "emoji": "📋", "schema": _obj_schema({"source": {"type": "string"}}), "handler": _approvals_list},
        {"name": "approvals_resolve", "description": "Resolve a pending unified approval by ID and dispatch upstream.", "emoji": "✅", "schema": _obj_schema({"approval_id": {"type": "string"}, "decision": {"type": "string", "enum": ["allow", "deny", "reply"]}, "reply_text": {"type": "string"}, "actor": {"type": "string"}}, ["approval_id", "decision"]), "handler": _approvals_resolve},
    ]
    return specs


def dispatch_approval_resolution(item: dict[str, Any], decision: str, *, reply_text: str = "") -> dict[str, Any]:
    """Forward a resolved approval decision to AGY Headless or Paseo when applicable."""
    src = str(item.get("source") or "")
    node = str(item.get("node") or "") or None
    req_id = str(item.get("request_id") or "")
    agent_id = str(item.get("agent_id") or "")
    try:
        if src in {"agy_permission", "agy_question"} and req_id:
            return respond_permission(node, req_id, decision, answer=reply_text or None)
        if src == "agy_question" and decision == "reply" and reply_text:
            return run_prompt(node, reply_text, session_id=agent_id or None)
        if src == "paseo_permission" and agent_id and req_id:
            behavior = "allow" if decision == "allow" else "deny"
            return paseo_respond_permission(agent_id, req_id, behavior=behavior, message=reply_text)
        if src == "paseo_question" and agent_id and reply_text:
            return paseo_send_prompt(agent_id, reply_text)
    except Exception as exc:
        return {"ok": False, "error": str(exc)}
    return {"ok": True, "dispatched": False, "source": src}


def register_hermes_tools(ctx: Any, ledger: ApprovalLedger) -> int:
    """Register all 18 LLM tools with Hermes PluginContext."""
    count = 0
    for spec in build_tool_specs(ledger):
        ctx.register_tool(
            name=spec["name"],
            toolset="agy_suite",
            schema=spec["schema"],
            handler=spec["handler"],
            description=spec["description"],
            emoji=spec["emoji"],
        )
        count += 1
    return count


__all__ = ["build_tool_specs", "dispatch_approval_resolution", "list_permissions", "register_hermes_tools"]


def _unused_type_hint() -> Callable[..., Any]:  # pragma: no cover
    return _dumps

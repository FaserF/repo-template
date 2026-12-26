"""Native Hermes slash commands (/agy, /paseo, /quota, /fleet + legacy /agy_* aliases)."""

from __future__ import annotations

import json
import shlex
from typing import Any

from aegisbot_bridge import (
    render_agy_status_card,
    render_fleet_card,
    render_paseo_card,
    render_quota_card,
    send_card,
)
from agy_node_client import (
    all_nodes_status,
    list_permissions,
    list_sessions,
    quotanap_action,
    resume_session,
    rotate_account,
    run_prompt,
    stop_node,
    switch_account,
    wake_node,
)
from config_store import (
    get_telegram_control_config,
    load_config,
    save_config,
    set_dotted_value,
)
from paseo_client import (
    paseo_list,
    paseo_list_pending_permissions,
    paseo_respond_permission,
    paseo_send_prompt,
    paseo_spawn,
    paseo_status,
    paseo_stop,
)
from telegram_control_config import DEFAULT_TELEGRAM_CONTROL, coerce_config_value
from unified_approvals import ApprovalLedger
from unified_quota import collect_quota_overview, rotate_best_account, set_relay_mode


def _parse_args(raw: Any) -> list[str]:
    if isinstance(raw, (list, tuple)):
        return [str(x) for x in raw]
    text = str(raw or "").strip()
    if not text:
        return []
    try:
        return shlex.split(text)
    except ValueError:
        return text.split()


def _handle_config_subcmd(parts: list[str], ctx: Any = None) -> str:
    if not parts:
        return json.dumps(get_telegram_control_config(), indent=2, ensure_ascii=False)
    if parts[0] == "reset-defaults":
        cfg = load_config(include_env=False)
        set_dotted_value(cfg, "modules.telegram_control", dict(DEFAULT_TELEGRAM_CONTROL))
        save_config(cfg)
        if ctx is not None and hasattr(ctx, "set_config"):
            ctx.set_config("telegram_control", dict(DEFAULT_TELEGRAM_CONTROL))
        return "Reset modules.telegram_control to recommended defaults."
    if len(parts) < 2:
        val = get_telegram_control_config()
        for seg in parts[0].split("."):
            val = val.get(seg) if isinstance(val, dict) else None
        return f"{parts[0]} = {json.dumps(val, ensure_ascii=False)}"
    dotted = parts[0]
    raw_val = " ".join(parts[1:])
    coerced = coerce_config_value(dotted, raw_val)
    cfg = load_config(include_env=False)
    set_dotted_value(cfg, f"modules.telegram_control.{dotted}", coerced)
    save_config(cfg)
    if ctx is not None and hasattr(ctx, "set_config"):
        ctx.set_config("telegram_control", cfg["modules"]["telegram_control"])
    return f"Updated telegram_control.{dotted} = {json.dumps(coerced, ensure_ascii=False)}"


def handle_agy_command(raw_args: Any = "", ctx: Any = None) -> str:
    """Execute /agy [status|sessions|perms|run|resume|switch|rotate|quotanap|wake|stop|config]."""
    parts = _parse_args(raw_args)
    sub = parts[0].lower() if parts else "status"
    rest = parts[1:]

    if sub == "config":
        return _handle_config_subcmd(rest, ctx)
    if sub == "status":
        nodes = all_nodes_status()
        title, body, kb, details = render_agy_status_card(nodes)
        send_card(title, body, inline_keyboard=kb, expandable_details=details, topic=str(get_telegram_control_config().get("topic_code") or "code"), tag="agy_status", replace_tag=True)
        return "\n".join(f"{n.get('node')}: {'ok' if n.get('ok') else 'offline'}" for n in nodes) or "No AGY nodes configured."
    if sub == "sessions":
        return json.dumps(list_sessions(rest[0] if rest else None), indent=2, ensure_ascii=False)[:3500]
    if sub == "perms":
        return json.dumps(list_permissions(rest[0] if rest else None), indent=2, ensure_ascii=False)[:3500]
    if sub == "run" and len(rest) >= 2:
        return json.dumps(run_prompt(rest[0], " ".join(rest[1:])), indent=2, ensure_ascii=False)[:3500]
    if sub == "resume":
        return json.dumps(resume_session(rest[0] if rest else None), indent=2, ensure_ascii=False)[:2000]
    if sub == "switch" and rest:
        if "@" in rest[0]:
            return json.dumps(switch_account(rest[1] if len(rest) > 1 else None, rest[0]), ensure_ascii=False)
        return json.dumps(switch_account(rest[0], rest[1] if len(rest) > 1 else ""), ensure_ascii=False)
    if sub == "rotate":
        return json.dumps(rotate_account(rest[0] if rest else None), ensure_ascii=False)
    if sub == "quotanap":
        act = rest[0] if rest else "status"
        node = rest[1] if len(rest) > 1 else None
        return json.dumps(quotanap_action(node, act), ensure_ascii=False)
    if sub == "wake" and rest:
        return json.dumps(wake_node(rest[0]), ensure_ascii=False)
    if sub == "stop" and rest:
        return json.dumps(stop_node(rest[0]), ensure_ascii=False)
    return "Usage: /agy [status|sessions|perms|run <node> <prompt>|resume [node]|switch <email>|rotate [node]|quotanap [act]|wake <node>|stop <node>|config [key] [val]|config reset-defaults]"


def handle_paseo_command(raw_args: Any = "") -> str:
    """Execute /paseo [list|status|spawn|prompt|perms|approve|deny|stop]."""
    parts = _parse_args(raw_args)
    sub = parts[0].lower() if parts else "list"
    rest = parts[1:]

    if sub == "list":
        data = paseo_list()
        agents = data.get("agents", []) if isinstance(data, dict) else (data if isinstance(data, list) else [])
        title, body, kb, details = render_paseo_card(agents)
        send_card(title, body, inline_keyboard=kb, expandable_details=details, topic=str(get_telegram_control_config().get("topic_code") or "code"), tag="paseo_list", replace_tag=True)
        return f"Paseo agents: {len(agents)}"
    if sub == "status" and rest:
        return json.dumps(paseo_status(rest[0]), indent=2, ensure_ascii=False)[:3500]
    if sub == "spawn" and len(rest) >= 2:
        return json.dumps(paseo_spawn(rest[0], " ".join(rest[1:])), indent=2, ensure_ascii=False)[:2000]
    if sub == "prompt" and len(rest) >= 2:
        return json.dumps(paseo_send_prompt(rest[0], " ".join(rest[1:])), indent=2, ensure_ascii=False)[:2000]
    if sub == "perms":
        return json.dumps(paseo_list_pending_permissions(), indent=2, ensure_ascii=False)[:3500]
    if sub in {"approve", "deny"} and len(rest) >= 2:
        behavior = "allow" if sub == "approve" else "deny"
        return json.dumps(paseo_respond_permission(rest[0], rest[1], behavior=behavior, message=" ".join(rest[2:])), ensure_ascii=False)
    if sub == "stop" and rest:
        return json.dumps(paseo_stop(rest[0]), ensure_ascii=False)
    return "Usage: /paseo [list|status <id>|spawn <repo> <prompt>|prompt <id> <text>|perms|approve <id> <req>|deny <id> <req>|stop <id>]"


def handle_quota_command(raw_args: Any = "", ctx: Any = None) -> str:
    """Execute /quota [overview|rotate|relay <mode>|warn <pct>|crit <pct>]."""
    parts = _parse_args(raw_args)
    sub = parts[0].lower() if parts else "overview"
    rest = parts[1:]

    if sub == "overview":
        snap = collect_quota_overview()
        title, body, kb, details = render_quota_card(snap)
        send_card(title, body, inline_keyboard=kb, expandable_details=details, topic=str(get_telegram_control_config().get("topic_infra") or "infra"), tag="quota_overview", replace_tag=True)
        return f"Best quota: {snap.get('best_available_pct')}% | relay={snap.get('relay_mode')}"
    if sub == "rotate":
        return json.dumps(rotate_best_account(rest[0] if rest else None), ensure_ascii=False)
    if sub == "relay" and rest:
        return json.dumps(set_relay_mode(rest[0]), ensure_ascii=False)
    if sub == "warn" and rest:
        return _handle_config_subcmd(["quota_warn_pct", rest[0]], ctx)
    if sub == "crit" and rest:
        return _handle_config_subcmd(["quota_critical_pct", rest[0]], ctx)
    return "Usage: /quota [overview|rotate|relay <off|omniroute|paseo|agx>|warn <pct>|crit <pct>]"


def handle_fleet_command(raw_args: Any = "", ledger: ApprovalLedger | None = None, ctx: Any = None) -> str:
    """Execute /fleet [status|wake <node>|stop <node>|approvals|config|reset-defaults]."""
    parts = _parse_args(raw_args)
    sub = parts[0].lower() if parts else "status"
    rest = parts[1:]

    if sub == "config":
        return _handle_config_subcmd(rest, ctx)
    if sub == "reset-defaults":
        return _handle_config_subcmd(["reset-defaults"], ctx)
    if sub == "approvals":
        pending = ledger.list_pending() if ledger else []
        return json.dumps({"count": len(pending), "approvals": pending}, indent=2, ensure_ascii=False)[:3500]
    if sub == "wake" and rest:
        return json.dumps(wake_node(rest[0]), ensure_ascii=False)
    if sub == "stop" and rest:
        return json.dumps(stop_node(rest[0]), ensure_ascii=False)
    if sub == "status":
        nodes = all_nodes_status()
        snap = collect_quota_overview()
        pending_count = len(ledger.list_pending()) if ledger else 0
        title, body, kb, details = render_fleet_card(nodes, pending_count, snap.get("best_available_pct"))
        send_card(title, body, inline_keyboard=kb, expandable_details=details, topic=str(get_telegram_control_config().get("topic_infra") or "infra"), tag="fleet_status", replace_tag=True)
        return f"Fleet online: {sum(1 for n in nodes if n.get('ok'))}/{len(nodes)} | pending={pending_count}"
    return "Usage: /fleet [status|wake <node>|stop <node>|approvals|config [key] [val]|reset-defaults]"


def register_hermes_commands(ctx: Any, tg_cfg: dict[str, Any], ledger: ApprovalLedger) -> list[str]:
    """Register all configured slash commands with `busy_policy='dispatch'`."""
    enabled = tg_cfg.get("commands_enabled") or {}
    registered: list[str] = []

    def _reg(name: str, fn: Any, desc: str, hint: str = "") -> None:
        ctx.register_command(name, fn, description=desc, args_hint=hint, busy_policy="dispatch")
        registered.append(name)

    if enabled.get("agy", True):
        _reg("agy", lambda args="": handle_agy_command(args, ctx), "Control Antigravity Headless nodes & live config", "[status|sessions|perms|run|resume|switch|rotate|quotanap|wake|stop|config]")
    if enabled.get("legacy_agy_aliases", True):
        _reg("agy_status", lambda args="": handle_agy_command(f"status {args}".strip(), ctx), "Alias for /agy status")
        _reg("agy_quota", lambda args="": handle_quota_command(f"overview {args}".strip(), ctx), "Alias for /quota overview")
        _reg("agy_switch", lambda args="": handle_agy_command(f"switch {args}".strip(), ctx), "Alias for /agy switch")
        _reg("agy_resume", lambda args="": handle_agy_command(f"resume {args}".strip(), ctx), "Alias for /agy resume")
        _reg("agy_wake", lambda args="": handle_agy_command(f"wake {args}".strip(), ctx), "Alias for /agy wake")
        _reg("agy_stop", lambda args="": handle_agy_command(f"stop {args}".strip(), ctx), "Alias for /agy stop")
    if enabled.get("paseo", True):
        _reg("paseo", handle_paseo_command, "Control Paseo coding agents & permissions", "[list|status|spawn|prompt|perms|approve|deny|stop]")
    if enabled.get("quota", True):
        _reg("quota", lambda args="": handle_quota_command(args, ctx), "View unified quotas, rotate accounts & switch relay", "[overview|rotate|relay|warn|crit]")
    if enabled.get("fleet", True):
        _reg("fleet", lambda args="": handle_fleet_command(args, ledger, ctx), "Fleet status, approvals & live config", "[status|wake|stop|approvals|config|reset-defaults]")
    return registered

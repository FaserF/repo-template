#!/usr/bin/env python3
"""Zero-dependency stdio MCP server + SEP-1865 MCP App Settings UI for faserf-agy-suite."""

from __future__ import annotations

import json
import subprocess
import sys
import threading
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

from auth_manager import (  # noqa: E402
    complete_oidc_callback,
    oidc_logout,
    redacted_status,
    set_service_credentials,
    start_oidc_flow,
)
from config_store import (  # noqa: E402
    RECOMMENDED_SKILLS,
    apply_skill_state,
    apply_theme_state,
    list_skill_states,
    load_config,
    plugin_root,
    save_config,
    set_dotted_value,
)
from doctor import run_doctor  # noqa: E402
from fleet_client import fleet_status, load_nodes  # noqa: E402
from fswarm_orchestrator import (  # noqa: E402
    dispatch_fswarm,
    get_fswarm_status,
    plan_fswarm,
    selftest_fswarm,
)
from issue_reporter_service import (  # noqa: E402
    capture_error,
    clear_github_auth,
    flush_outbox,
    get_issue_reporter_status,
    github_auth_status,
    list_drafts,
    poll_github_device_flow,
    start_github_device_flow,
    submit_draft,
    validate_and_save_github_pat,
)
from mcp_tools import APP_URI, get_tool_defs  # noqa: E402
from mcp_workflow_handlers import handle_workflow_mcp_tool  # noqa: E402
from mcphub_proxy import call_mcphub_tool  # noqa: E402
from paseo_client import paseo_list  # noqa: E402
from prompt_optimizer import optimize_prompt  # noqa: E402
from repo_scaffold import create_scaffold, plan_scaffold  # noqa: E402
from ssh_client import discover_ssh_hosts, ssh_exec  # noqa: E402
from suite_logger import (  # noqa: E402
    clear_logs,
    export_logs_jsonl,
    get_recent_logs,
    ingest_frontend_events,
    install_global_excepthooks,
    log_event,
    register_error_callback,
)
from swarm_pane import build_swarm_pane_plan, write_swarm_pane_plan  # noqa: E402
from swarm_review import plan_swarm_review, run_swarm_review  # noqa: E402

install_global_excepthooks("mcp_server")
register_error_callback(
    lambda rec: capture_error(
        str(rec.get("error_type") or rec.get("level") or "Error"),
        str(rec.get("message") or ""),
        category="frontend" if rec.get("origin") == "frontend" else "backend",
        stack_trace=str(rec.get("traceback") or rec.get("stack") or ""),
        context={"source": rec.get("source"), "trace_id": rec.get("trace_id")},
    )
)

PROTOCOL_VERSION = "2025-11-25"


def _settings_html() -> str:
    path = plugin_root() / "ui" / "settings.html"
    return path.read_text(encoding="utf-8") if path.is_file() else "<h3>Missing ui/settings.html</h3>"


def _snapshot() -> dict[str, Any]:
    return {
        "config": load_config(),
        "skills": list_skill_states(),
        "recommended_skills": sorted(RECOMMENDED_SKILLS),
        "auth": redacted_status(),
        "ssh_hosts": discover_ssh_hosts(),
        "fleet_nodes": load_nodes(),
        "fswarm": get_fswarm_status(),
        "issue_reporter": get_issue_reporter_status(fast=True),
        "themes_active": len(list((plugin_root() / "themes").glob("*.json"))),
    }


def _call_tool(name: str, args: dict[str, Any]) -> dict[str, Any]:
    if name.startswith("suite_autopilot_"):
        from mcp_autopilot_handlers import handle_autopilot_mcp_tool

        res = handle_autopilot_mcp_tool(name, args)
        if res is not None:
            return {"content": [{"type": "text", "text": json.dumps(res, ensure_ascii=False)}], "structuredContent": res}
    if name.startswith("suite_scrum_"):
        from mcp_scrum_handlers import handle_scrum_mcp_tool

        res = handle_scrum_mcp_tool(name, args)
        if res is not None:
            return {"content": [{"type": "text", "text": json.dumps(res, ensure_ascii=False)}], "structuredContent": res}
    if name in ("open_suite_settings", "suite_get_config"):
        snap = _snapshot()
        return {
            "content": [{"type": "text", "text": f"FaserF AGY Suite ready (fallback={snap['config']['modules']['relay']['mode']}, opt={snap['config']['modules']['prompt_optimizer']['enabled']})."}],
            "structuredContent": snap,
        }
    if name == "suite_update_config":
        cfg = load_config(include_env=False)
        key, val = str(args["key"]), args["value"]
        set_dotted_value(cfg, key, val)
        save_config(cfg)
        if key == "modules.theme.enabled":
            apply_theme_state(bool(val))
        return {"content": [{"type": "text", "text": f"Updated {key}"}], "structuredContent": _snapshot()}
    if name == "suite_toggle_skill":
        skill_name, enabled = str(args["name"]), bool(args["enabled"])
        apply_skill_state(skill_name, enabled)
        cfg = load_config(include_env=False)
        cfg.setdefault("skills", {})[skill_name] = enabled
        save_config(cfg)
        return {"content": [{"type": "text", "text": f"Skill {skill_name} -> {enabled}"}], "structuredContent": _snapshot()}
    if name == "suite_reset_skills":
        cfg = load_config(include_env=False)
        for s_name in list_skill_states():
            en = s_name in RECOMMENDED_SKILLS
            apply_skill_state(s_name, en)
            cfg.setdefault("skills", {})[s_name] = en
        save_config(cfg)
        return {"content": [{"type": "text", "text": "Reset skills to recommended defaults."}], "structuredContent": _snapshot()}
    if name == "suite_set_relay_mode":
        mode = str(args["mode"])
        cfg = load_config(include_env=False)
        cfg["modules"]["relay"]["mode"] = mode
        save_config(cfg)
        return {"content": [{"type": "text", "text": f"Fallback mode set to {mode}."}], "structuredContent": _snapshot()}
    if name == "suite_set_service_cred":
        svc = str(args["service"])
        url = str(args.get("url") or "").strip()
        tok = str(args.get("token") or "").strip()
        if url:
            cfg = load_config(include_env=False)
            cfg.setdefault("services", {})["embed_url" if svc == "vector" else f"{svc}_url"] = url.rstrip("/")
            save_config(cfg)
        set_service_credentials(svc, url=url, token=tok)
        return {"content": [{"type": "text", "text": f"Saved credentials for {svc}."}], "structuredContent": _snapshot()}
    if name == "suite_start_oidc_login":
        cfg = load_config()
        issuer = str(args.get("issuer_url") or cfg["services"].get("oidc_issuer_url") or "")
        client_id = str(args.get("client_id") or cfg["services"].get("oidc_client_id") or "")
        res = start_oidc_flow(issuer, client_id, open_browser=False)
        snap = _snapshot()
        snap["oidc_flow"] = res
        return {"content": [{"type": "text", "text": f"OIDC login ready: {res['auth_url']}"}], "structuredContent": snap}
    if name == "suite_complete_oidc_login":
        res = complete_oidc_callback(str(args["callback_input"]))
        return {"content": [{"type": "text", "text": f"OIDC signed in: {res.get('subject')}"}], "structuredContent": _snapshot()}
    if name == "suite_oidc_logout":
        oidc_logout()
        return {"content": [{"type": "text", "text": "Signed out of HA OIDC SSO."}], "structuredContent": _snapshot()}
    if name == "suite_doctor":
        doc = run_doctor()
        return {"content": [{"type": "text", "text": json.dumps(doc, indent=2)}], "structuredContent": doc}
    if name == "suite_upsert_ssh_host":
        alias = str(args["alias"]).strip()
        cfg = load_config(include_env=False)
        hosts = [h for h in (cfg.setdefault("ssh", {}).get("hosts") or []) if h.get("alias") != alias]
        hosts.append({
            "alias": alias,
            "ssh_host": str(args.get("ssh_host") or alias).strip(),
            "fallback_hosts": [str(x).strip() for x in (args.get("fallback_hosts") or []) if str(x).strip()],
            "role": str(args.get("role") or "node").strip(),
            "mcphub_tool": str(args.get("mcphub_tool") or "").strip(),
            "require_approval": bool(args.get("require_approval", False)),
        })
        cfg["ssh"]["hosts"] = hosts
        save_config(cfg)
        return {"content": [{"type": "text", "text": f"Saved SSH host {alias}."}], "structuredContent": _snapshot()}
    if name == "suite_delete_ssh_host":
        alias = str(args["alias"]).strip()
        cfg = load_config(include_env=False)
        cfg.setdefault("ssh", {})["hosts"] = [h for h in (cfg.get("ssh", {}).get("hosts") or []) if h.get("alias") != alias]
        save_config(cfg)
        return {"content": [{"type": "text", "text": f"Removed SSH host {alias}."}], "structuredContent": _snapshot()}
    if name == "suite_upsert_fleet_node":
        node_name = str(args["name"]).strip()
        cfg = load_config(include_env=False)
        nodes = [n for n in (cfg.setdefault("services", {}).get("fleet_nodes") or []) if n.get("name") != node_name]
        nodes.append({
            "name": node_name,
            "url": str(args["url"]).strip().rstrip("/"),
            "role": str(args.get("role") or "worker").strip(),
            "capabilities": list(args.get("capabilities") or []),
            "domains": [str(d).strip().lower() for d in (args.get("domains") or []) if str(d).strip()],
            "keywords": [str(k).strip().lower() for k in (args.get("keywords") or []) if str(k).strip()],
            "wake_tool": str(args.get("wake_tool") or "").strip(),
            "require_approval": bool(args.get("require_approval", False)),
        })
        cfg["services"]["fleet_nodes"] = nodes
        save_config(cfg)
        return {"content": [{"type": "text", "text": f"Saved fleet node {node_name}."}], "structuredContent": _snapshot()}
    if name == "suite_delete_fleet_node":
        node_name = str(args["name"]).strip()
        cfg = load_config(include_env=False)
        cfg.setdefault("services", {})["fleet_nodes"] = [
            n for n in (cfg.get("services", {}).get("fleet_nodes") or []) if n.get("name") != node_name
        ]
        save_config(cfg)
        return {"content": [{"type": "text", "text": f"Removed fleet node {node_name}."}], "structuredContent": _snapshot()}
    if name == "suite_mcphub_call":
        res = call_mcphub_tool(str(args["tool_name"]), args.get("arguments") or {})
        return {"content": [{"type": "text", "text": json.dumps(res, ensure_ascii=False)}], "structuredContent": res}
    if name == "suite_omniroute_optimize":
        res = optimize_prompt(str(args["prompt"]), force=True)
        return {"content": [{"type": "text", "text": json.dumps(res, ensure_ascii=False)}], "structuredContent": res}
    if name == "suite_paseo_list":
        try:
            out = json.dumps(paseo_list(), indent=2, ensure_ascii=False)
        except Exception as exc:
            out = json.dumps({"ok": False, "error": str(exc)})
        return {"content": [{"type": "text", "text": out}]}
    if name == "suite_ssh_hosts":
        hosts = discover_ssh_hosts()
        return {"content": [{"type": "text", "text": json.dumps(hosts, indent=2)}], "structuredContent": {"hosts": hosts}}
    if name == "suite_ssh_exec":
        timeout_arg = int(args["timeout_s"]) if args.get("timeout_s") is not None else None
        res = ssh_exec(str(args["host"]), str(args["command"]), timeout_s=timeout_arg, approved=bool(args.get("approved", False)))
        return {"content": [{"type": "text", "text": json.dumps(res, ensure_ascii=False)}], "structuredContent": res}
    if name == "suite_fleet_status":
        nodes = fleet_status()
        return {"content": [{"type": "text", "text": json.dumps(nodes, indent=2)}], "structuredContent": {"nodes": nodes}}
    if name in ("suite_build_run", "suite_build_status"):
        from mcp_build_handlers import handle_build_tool

        return handle_build_tool(name, args)
    if name == "suite_fswarm_plan":
        plan = plan_fswarm(
            str(args["goal"]),
            subtasks=args.get("subtasks") if isinstance(args.get("subtasks"), list) else None,
            force_mode=str(args.get("mode") or ""),
            repo=str(args.get("repo") or ""),
        )
        return {"content": [{"type": "text", "text": json.dumps(plan, indent=2)}], "structuredContent": plan}
    if name == "suite_fswarm_dispatch":
        timeout_arg = int(args["timeout_s"]) if args.get("timeout_s") is not None else None
        strict_arg = bool(args["strict_zero_host"]) if args.get("strict_zero_host") is not None else None
        res = dispatch_fswarm(
            str(args["goal"]),
            subtasks=args.get("subtasks") if isinstance(args.get("subtasks"), list) else None,
            dry_run=bool(args.get("dry_run", False)),
            approved=bool(args.get("approved", False)),
            timeout_s=timeout_arg,
            force_mode=str(args.get("mode") or ""),
            repo=str(args.get("repo") or ""),
            strict_zero_host=strict_arg,
        )
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res}
    if name == "suite_swarm_review_plan":
        plan = plan_swarm_review(
            str(args.get("repo_path") or "."),
            pillars=str(args.get("pillars") or "all"),
            mode=str(args.get("mode") or "autopilot"),
            force_fswarm_mode=str(args.get("fswarm_mode") or ""),
        )
        return {"content": [{"type": "text", "text": json.dumps(plan, indent=2)}], "structuredContent": plan}
    if name == "suite_swarm_review_run":
        timeout_arg = int(args["timeout_s"]) if args.get("timeout_s") is not None else None
        res = run_swarm_review(
            str(args.get("repo_path") or "."),
            pillars=str(args.get("pillars") or "all"),
            mode=str(args.get("mode") or "audit-only"),
            dry_run=bool(args.get("dry_run", False)),
            force_fswarm_mode=str(args.get("fswarm_mode") or ""),
            strict_zero_host=bool(args.get("strict_zero_host", False)),
            timeout_s=timeout_arg,
        )
        return {"content": [{"type": "text", "text": res["markdown"]}], "structuredContent": res}
    if name == "suite_swarm_pane_write":
        conv_id = str(args.get("conv_id") or "").strip()
        raw_plan = args.get("plan")
        if isinstance(raw_plan, dict) and raw_plan.get("tasks"):
            goal = raw_plan.get("goal") or {}
            pane_plan = build_swarm_pane_plan(str(args.get("goal_title") or goal.get("title") or "Swarm Review Overview"), str(args.get("goal_line") or goal.get("line") or "Coordinate parallel workers and verify."), dict(raw_plan.get("tasks") or {}), list(raw_plan.get("threads") or []))
        else:
            pane_plan = plan_swarm_review(str(args.get("repo_path") or "."), pillars="all")["swarm_pane_plan"]
        out_path = write_swarm_pane_plan(conv_id, pane_plan)
        payload = {"ok": True, "path": str(out_path), "plan": pane_plan}
        return {"content": [{"type": "text", "text": json.dumps(payload, indent=2)}], "structuredContent": payload}
    if name == "suite_scaffold_repo":
        dry = bool(args.get("dry_run", True))
        kwargs = {
            "repo_type": str(args.get("repo_type") or "python"),
            "owner": str(args.get("owner") or ""),
            "visibility": str(args.get("visibility") or ""),
            "target_dir": str(args.get("target_dir") or ""),
        }
        res = plan_scaffold(str(args["name"]), **kwargs) if dry else create_scaffold(str(args["name"]), dry_run=False, **kwargs)
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": res}
    if name == "suite_fswarm_status":
        st = get_fswarm_status()
        return {"content": [{"type": "text", "text": json.dumps(st, indent=2)}], "structuredContent": st}
    if name == "suite_fswarm_selftest":
        st = selftest_fswarm()
        return {"content": [{"type": "text", "text": json.dumps(st, indent=2)}], "structuredContent": st}
    if name == "suite_refresh_theme_scene":
        proc = subprocess.run(["node", str(SCRIPT_DIR / "update-scene.mjs")], capture_output=True, text=True, timeout=20, check=False)
        msg = (proc.stdout or proc.stderr or "scene updated").strip()
        return {"content": [{"type": "text", "text": msg}], "structuredContent": _snapshot()}
    if name == "suite_logs_get":
        recs = get_recent_logs(limit=int(args.get("limit") or 100), origin=str(args.get("origin") or ""), level=str(args.get("level") or ""))
        return {"content": [{"type": "text", "text": f"{len(recs)} log entries."}], "structuredContent": {"logs": recs, "jsonl": export_logs_jsonl(limit=100)}}
    if name == "suite_logs_ingest":
        res = ingest_frontend_events(list(args.get("events") or []))
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": res}
    if name == "suite_logs_clear":
        res = clear_logs()
        return {"content": [{"type": "text", "text": "Logs cleared."}], "structuredContent": res}
    if name == "suite_issues_status":
        st = {**get_issue_reporter_status(), "drafts": list_drafts()}
        return {"content": [{"type": "text", "text": json.dumps(st, indent=2)}], "structuredContent": st}
    if name == "suite_issues_preview":
        res = capture_error(
            str(args.get("error_type") or "SampleError"),
            str(args.get("message") or "Diagnostic preview generated by FaserF AGY Suite."),
            stack_trace=str(args.get("stack_trace") or ""),
            force_preview=True,
        )
        return {"content": [{"type": "text", "text": json.dumps(res, indent=2)}], "structuredContent": {**get_issue_reporter_status(), "drafts": list_drafts(), "preview": res}}
    if name == "suite_issues_submit":
        res = submit_draft(str(args["fingerprint"]))
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": {**res, "drafts": list_drafts()}, "isError": not res.get("ok")}
    if name == "suite_issues_flush":
        res = flush_outbox()
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": {**res, "drafts": list_drafts()}}
    if name == "suite_github_auth_status":
        st = github_auth_status()
        return {"content": [{"type": "text", "text": json.dumps(st)}], "structuredContent": st}
    if name == "suite_github_pat_save":
        res = validate_and_save_github_pat(str(args["token"]))
        return {"content": [{"type": "text", "text": f"GitHub connected as {res.get('login')}"}], "structuredContent": _snapshot()}
    if name == "suite_github_auth_clear":
        clear_github_auth()
        return {"content": [{"type": "text", "text": "Cleared stored GitHub token."}], "structuredContent": _snapshot()}
    if name == "suite_github_device_start":
        res = start_github_device_flow(str(args["client_id"]))
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": res}
    if name == "suite_github_device_poll":
        res = poll_github_device_flow(str(args["client_id"]), str(args["device_code"]))
        snap = _snapshot() if res.get("ok") else res
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": snap}
    if name == "suite_stats_get":
        from stats_engine import compute_stats

        st = compute_stats(
            time_range=str(args.get("range") or "24h"), view=str(args.get("view") or "all"),
            backend=str(args.get("backend") or ""), category=str(args.get("category") or ""),
            status=str(args.get("status") or ""), problem_type=str(args.get("problem_type") or ""),
            repo=str(args.get("repo") or ""), mode=str(args.get("mode") or ""),
            include_external=args.get("include_external") if isinstance(args.get("include_external"), bool) else None,
        )
        return {"content": [{"type": "text", "text": json.dumps(st, indent=2, ensure_ascii=False)}], "structuredContent": st}
    if name == "suite_stats_sync":
        from telemetry_pg_sync import sync_to_postgres

        res = sync_to_postgres()
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": res, "isError": not res.get("ok")}
    if name == "suite_stats_apply_tuning":
        from stats_engine import apply_tuning_suggestion

        res = apply_tuning_suggestion(str(args["suggestion_id"]), time_range=str(args.get("range") or "7d"))
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": {**res, "config": _snapshot()["config"]} if res.get("ok") else res, "isError": not res.get("ok")}
    if name == "suite_stats_reset":
        from telemetry_store import reset_telemetry

        res = reset_telemetry()
        return {"content": [{"type": "text", "text": json.dumps(res)}], "structuredContent": res}
    wf_res = handle_workflow_mcp_tool(name, args)
    if wf_res is not None:
        return wf_res
    from mcp_control_handlers import handle_control_mcp_tool
    from mcp_mascot_handlers import handle_mascot_mcp_tool

    extra_res = handle_mascot_mcp_tool(name, args) or handle_control_mcp_tool(name, args)
    if extra_res is not None:
        return extra_res
    raise ValueError(f"Unknown tool: {name}")


def _plugin_version() -> str:
    manifest = plugin_root() / "plugin.json"
    if manifest.is_file():
        try:
            ver = str(json.loads(manifest.read_text(encoding="utf-8")).get("version") or "").strip()
            if ver:
                return ver
        except (OSError, json.JSONDecodeError) as exc:
            log_event("debug", "mcp_server", f"Could not read plugin.json version: {exc}", emit_stderr=False)
    return "1.7.0"


def handle_request(req: dict[str, Any]) -> dict[str, Any] | None:
    """Process one JSON-RPC 2.0 message and return a response dict (or None for notifications)."""
    method = req.get("method")
    req_id = req.get("id")
    params = req.get("params") or {}
    if req_id is None:
        return None
    try:
        if method == "initialize":
            return {"jsonrpc": "2.0", "id": req_id, "result": {"protocolVersion": PROTOCOL_VERSION, "capabilities": {"tools": {}, "resources": {}}, "serverInfo": {"name": "suite", "version": _plugin_version()}}}
        if method == "ping":
            return {"jsonrpc": "2.0", "id": req_id, "result": {}}
        if method == "tools/list":
            return {"jsonrpc": "2.0", "id": req_id, "result": {"tools": get_tool_defs()}}
        if method == "tools/call":
            t_name = str(params.get("name") or "")
            t_args = dict(params.get("arguments") or {})
            t_def = next((t for t in get_tool_defs() if t["name"] == t_name), None)
            if t_def is not None:
                missing = [k for k in ((t_def.get("inputSchema") or {}).get("required") or []) if k not in t_args]
                if missing:
                    return {"jsonrpc": "2.0", "id": req_id, "error": {"code": -32602, "message": f"Missing required argument(s) for {t_name}: {', '.join(missing)}"}}
            result = _call_tool(t_name, t_args)
            return {"jsonrpc": "2.0", "id": req_id, "result": result}
        if method == "resources/list":
            return {"jsonrpc": "2.0", "id": req_id, "result": {"resources": [{"uri": APP_URI, "name": "FaserF AGY Suite Settings", "mimeType": "text/html;profile=mcp-app", "_meta": {"ui": {"prefersBorder": False}}}]}}
        if method == "resources/read":
            if params.get("uri") == APP_URI:
                return {"jsonrpc": "2.0", "id": req_id, "result": {"contents": [{"uri": APP_URI, "mimeType": "text/html;profile=mcp-app", "text": _settings_html(), "_meta": {"ui": {"prefersBorder": False}}}]}}
            raise ValueError(f"Unknown resource URI: {params.get('uri')}")
        return {"jsonrpc": "2.0", "id": req_id, "error": {"code": -32601, "message": f"Method not found: {method}"}}
    except Exception as exc:
        log_event("error", f"mcp_server.{method or 'unknown'}", f"RPC failed: {exc}", error=exc, emit_stderr=False)
        return {"jsonrpc": "2.0", "id": req_id, "error": {"code": -32000, "message": str(exc)}}


_STDOUT_LOCK = threading.Lock()


def _write_response(resp: dict[str, Any] | None) -> bool:
    if resp is None:
        return True
    line = json.dumps(resp, ensure_ascii=False) + "\n"
    try:
        with _STDOUT_LOCK:
            sys.stdout.write(line)
            sys.stdout.flush()
        return True
    except BrokenPipeError:
        return False


def _handle_and_reply(req: dict[str, Any]) -> None:
    _write_response(handle_request(req))


def main() -> int:
    from mascot_wallpaper import start_wallpaper_clock

    start_wallpaper_clock()
    try:
        with ThreadPoolExecutor(max_workers=8) as pool:
            for line in sys.stdin:
                line = line.strip()
                if not line:
                    continue
                try:
                    msg = json.loads(line)
                except json.JSONDecodeError:
                    continue
                if msg.get("method") == "tools/call" and msg.get("id") is not None:
                    pool.submit(_handle_and_reply, msg)
                elif not _write_response(handle_request(msg)):
                    return 0
    except BrokenPipeError:
        return 0
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

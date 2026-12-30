#!/usr/bin/env python3
"""Unified CLI for FaserF AGY Suite (config, skills, theme, auth, relay, optimizer, ssh, sync)."""

from __future__ import annotations

import json
import os
import subprocess
import sys
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

from auth_manager import (  # noqa: E402
    oidc_pkce_login,
    redacted_status,
    set_service_credentials,
)
from cli_workflow import handle_workflow_cli  # noqa: E402
from config_store import (  # noqa: E402
    RECOMMENDED_SKILLS,
    apply_skill_state,
    apply_theme_state,
    config_path,
    default_config,
    get_dotted_value,
    list_skill_states,
    load_config,
    plugin_root,
    save_config,
    set_dotted_value,
)
from doctor import run_doctor  # noqa: E402
from fswarm_orchestrator import (  # noqa: E402
    dispatch_fswarm,
    get_fswarm_status,
    plan_fswarm,
    selftest_fswarm,
)
from issue_reporter_service import (  # noqa: E402
    capture_error,
    flush_outbox,
    get_issue_reporter_status,
    github_auth_status,
    list_drafts,
    submit_draft,
)
from mcphub_proxy import call_mcphub_tool  # noqa: E402
from omniroute_client import chat_completion  # noqa: E402
from paseo_client import paseo_spawn  # noqa: E402
from prompt_optimizer import optimize_prompt  # noqa: E402
from repo_scaffold import create_scaffold, plan_scaffold  # noqa: E402
from sanitize_rules_frontmatter import sanitize_dir  # noqa: E402
from ssh_client import discover_ssh_hosts, ssh_exec, ssh_push_dir  # noqa: E402
from suite_cli_parser import build_parser as _build_parser  # noqa: E402
from suite_logger import (  # noqa: E402
    clear_logs,
    export_logs_jsonl,
    get_recent_logs,
    install_global_excepthooks,
)
from swarm_review import plan_swarm_review, run_swarm_review  # noqa: E402
from sync_platforms import sync_platform  # noqa: E402


def _parse_scalar(raw: str) -> Any:
    low = raw.strip().lower()
    if low in ("true", "false"):
        return low == "true"
    if raw.strip().startswith(("[", "{")):
        return json.loads(raw)
    for conv in (int, float):
        try:
            return conv(raw)
        except ValueError:
            continue
    return raw


_SENSITIVE_JSON_KEYS = frozenset({
    "secret",
    "token",
    "password",
    "passphrase",
    "api_key",
    "access_token",
    "refresh_token",
    "client_secret",
    "oidc_client_secret",
    "authorization",
    "pg_dsn",
    "dsn",
})


def _redact_json(data: Any) -> Any:
    if isinstance(data, dict):
        return {
            k: "[REDACTED]"
            if str(k).lower() in _SENSITIVE_JSON_KEYS and isinstance(v, str) and v
            else _redact_json(v)
            for k, v in data.items()
        }
    if isinstance(data, list):
        return [_redact_json(item) for item in data]
    return data


def _print_json(data: Any) -> None:
    print(json.dumps(_redact_json(data), indent=2, ensure_ascii=False))


def _relay_call(target: str, prompt: str, *, dry_run: bool = False) -> dict[str, Any]:
    cfg = load_config()
    if target == "auto":
        target = str(cfg["modules"]["relay"]["mode"])
    if target == "off":
        return {"ok": False, "error": "Relay mode is off. Pass --target omniroute|paseo|agx."}
    if dry_run:
        return {"ok": True, "dry_run": True, "target": target, "prompt_chars": len(prompt)}
    if target == "agx":
        from fswarm_backends import exec_agx

        try:
            out = exec_agx({"id": "relay", "title": "AGX Relay", "prompt": prompt, "domain": "research"}, timeout_s=90, cfg=cfg)
            return {"ok": True, "target": "agx", "output": out}
        except Exception as exc:
            return {"ok": False, "target": "agx", "output": str(exc)}
    if target == "omniroute":
        model = str(cfg["modules"]["relay"].get("omniroute_model") or "auto/smart")
        try:
            from telemetry_store import record_event

            out = chat_completion(prompt, model=model, timeout=90)
            record_event(category="relay", action="cli_relay", backend="omniroute", status="ok", ok=True, saved_tokens=max(100, (len(prompt) + len(out)) // 4), is_estimated=True)
            return {"ok": True, "target": "omniroute", "model": model, "output": out}
        except Exception as exc:
            return {"ok": False, "target": "omniroute", "model": model, "output": str(exc)}
    repo = str(cfg["modules"]["relay"].get("paseo_repo") or "").strip()
    try:
        out = paseo_spawn(repo, prompt, mode="coding")
        return {"ok": True, "target": "paseo", "output": out}
    except Exception as exc:
        return {"ok": False, "target": "paseo", "output": str(exc)}


def main(argv: list[str] | None = None) -> int:
    # Delegate heavy subcommands directly to existing stdlib CLIs
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    direct = {"stats": "stats_cli.py", "fleet": "fleet_cli.py", "offload": "offload_cli.py", "autopilot": "autopilot_cli.py"}
    if raw_argv and raw_argv[0] in (*direct, "memory"):
        sub_cmd, rest = raw_argv[0], raw_argv[1:]
        if sub_cmd in direct:
            script = SCRIPT_DIR / direct[sub_cmd]
        elif rest and rest[0] == "sync":
            script, rest = SCRIPT_DIR / "cli_sync.py", rest[1:]
        else:
            script = SCRIPT_DIR / "cli_query.py"
            rest = rest[1:] if rest and rest[0] == "query" else rest
        return subprocess.call([sys.executable, str(script), *rest])

    args = _build_parser().parse_args(raw_argv)

    install_global_excepthooks("suite_cli")
    wf_rc = handle_workflow_cli(args)
    if wf_rc is not None:
        return wf_rc
    if args.cmd == "logs":
        if args.action == "list":
            _print_json(get_recent_logs(limit=args.limit, origin=args.origin, level=args.level))
        elif args.action == "export":
            print(export_logs_jsonl(limit=args.limit))
        elif args.action == "audit":
            from log_audit import format_log_audit_markdown, run_log_audit

            rep = run_log_audit(area=args.area or None, hosts=args.host or None, mode=args.mode, window_hours=args.window_hours, max_lines=args.max_lines, dry_run=args.dry_run)
            print(format_log_audit_markdown(rep)) if args.format == "markdown" else _print_json(rep)
        else:
            _print_json(clear_logs())
        return 0
    if args.cmd == "issues":
        handlers = {"status": get_issue_reporter_status, "auth": github_auth_status, "drafts": list_drafts, "flush": flush_outbox}
        if args.action in handlers:
            _print_json(handlers[args.action]())
            return 0
        if args.action == "preview":
            _print_json(capture_error(args.error_type, args.message, force_preview=True))
            return 0
        res = submit_draft(args.fingerprint)
        _print_json(res)
        return 0 if res.get("ok") else 1
    if args.cmd == "doctor":
        doc = run_doctor()
        _print_json(doc)
        return 0 if doc["ok"] else 1
    if args.cmd == "statusline":
        cfg = load_config()
        mods = cfg["modules"]
        relay = mods["relay"]["mode"]
        fs = get_fswarm_status()
        opt = "OPT" if mods["prompt_optimizer"]["enabled"] else "off"
        skills = list_skill_states()
        mode_tag = {"zero_host_dag": "DAG", "subagent_hybrid": "SUB"}.get(fs["effective_mode"], "HYB")
        from stats_engine import get_statusline_snippet

        sn = get_statusline_snippet()
        tail = f" | {sn}" if sn else ""
        print(f"FaserF {mode_tag} | relay:{relay} | opt:{opt} | sk:{sum(skills.values())}/{len(skills)}{tail}")
        return 0
    if args.cmd == "fswarm":
        subtasks_parsed = json.loads(args.subtasks_json) if getattr(args, "subtasks_json", "") else None
        if args.action == "status":
            _print_json(get_fswarm_status())
        elif args.action == "selftest":
            res = selftest_fswarm()
            _print_json(res)
            return 0 if res.get("ok") else 1
        elif args.action == "plan":
            _print_json(plan_fswarm(args.goal, subtasks=subtasks_parsed, force_mode=args.mode, repo=args.repo))
        else:
            _print_json(dispatch_fswarm(args.goal, subtasks=subtasks_parsed, dry_run=args.dry_run, approved=args.approved, force_mode=args.mode, repo=args.repo, timeout_s=args.timeout, strict_zero_host=True if args.strict_zero_host else None))
        return 0
    if args.cmd == "review":
        if args.action == "fleet":
            from swarm_review_fleet import (
                init_ledger,
                load_ledger,
                plan_fleet_review,
                render_ledger_markdown,
                update_ledger_entry,
            )
            if args.fleet_action == "plan":
                repo_list = [r.strip() for r in args.repos.split(",") if r.strip()] or None
                res = plan_fleet_review(args.manifest, args.repos_root, archetype=args.archetype, include_forks=args.include_forks, wave_size=args.wave_size, repos=repo_list, scan=not args.no_scan)
                if args.init_ledger:
                    init_ledger(args.init_ledger, res)
                _print_json(res)
                return 0
            if args.fleet_action == "status":
                ledger = load_ledger(args.ledger)
                print(render_ledger_markdown(ledger)) if args.format == "markdown" else _print_json(ledger)
                return 0
            if args.fleet_action == "render":
                md = render_ledger_markdown(load_ledger(args.ledger))
                if args.out:
                    Path(args.out).write_text(md, encoding="utf-8")
                    _print_json({"ok": True, "out": args.out})
                else:
                    print(md)
                return 0
            entry = update_ledger_entry(
                args.ledger, args.repo,
                status=args.status or None, notes=args.notes or None,
                commits=[args.commit] if args.commit else None,
                ha_dev_verified=True if args.ha_dev_verified else None,
                playwright_checked=True if args.playwright_checked else None,
            )
            _print_json({"ok": True, "entry": entry})
            return 0
        if args.action == "pane":
            from swarm_pane import build_swarm_pane_plan, write_swarm_pane_plan
            plan = plan_swarm_review(args.repo, pillars="all")["swarm_pane_plan"]
            if args.goal:
                plan = build_swarm_pane_plan(args.goal, plan["goal"]["line"], plan["tasks"], plan["threads"])
            out = write_swarm_pane_plan(args.conv_id, plan)
            _print_json({"ok": True, "path": str(out), "plan": plan})
            return 0
        if args.action == "plan":
            res = plan_swarm_review(args.path, pillars=args.pillars, mode=args.mode, force_fswarm_mode=args.fswarm_mode)
            if args.format == "markdown":
                from swarm_review import format_review_markdown
                print(format_review_markdown(res))
            else:
                _print_json(res)
            return 0
        res = run_swarm_review(args.path, pillars=args.pillars, mode=args.mode, dry_run=args.dry_run, force_fswarm_mode=args.fswarm_mode, strict_zero_host=args.strict_zero_host, timeout_s=args.timeout)
        print(res["markdown"]) if args.format == "markdown" else _print_json(res)
        return 0
    if args.cmd == "scaffold":
        if args.action == "plan":
            _print_json(plan_scaffold(args.name, repo_type=args.repo_type, owner=args.owner, visibility=args.visibility, target_dir=args.target_dir))
            return 0
        res = create_scaffold(args.name, repo_type=args.repo_type, owner=args.owner, visibility=args.visibility, target_dir=args.target_dir, dry_run=args.dry_run)
        _print_json(res)
        return 0 if res.get("ok", True) else 1
    if args.cmd in ("status", "health"):
        cfg = load_config()
        skills = list_skill_states()
        auth_status = redacted_status()
        services_status = auth_status.get("services") or {}
        _print_json(
            {
                "plugin": "faserf-agy-suite",
                "root": str(plugin_root()),
                "config_file": str(config_path()),
                "platform": cfg["platform"],
                "modules": cfg["modules"],
                "skills": {"enabled": sum(skills.values()), "total": len(skills)},
                "themes_active": len(list((plugin_root() / "themes").glob("*.json"))),
                "auth": auth_status,
                "ssh_hosts_count": len(discover_ssh_hosts()),
                "tokens_present": {
                    s: bool((services_status.get(s) or {}).get("has_token"))
                    for s in ("mcphub", "omniroute", "paseo")
                },
            }
        )
        return 0
    if args.cmd == "config":
        if args.action == "show":
            _print_json(load_config())
        elif args.action == "get":
            _print_json({"key": args.key, "value": get_dotted_value(load_config(), args.key)})
        elif args.action == "set":
            cfg = load_config(include_env=False)
            val = _parse_scalar(args.value)
            set_dotted_value(cfg, args.key, val)
            save_config(cfg)
            if args.key == "modules.theme.enabled":
                apply_theme_state(bool(val))
            _print_json({"ok": True, "key": args.key, "value": val})
        elif args.action == "reset":
            save_config(default_config())
            _print_json({"ok": True, "reset": True})
        return 0
    if args.cmd == "skills":
        if args.action == "list":
            _print_json(list_skill_states())
        elif args.action in ("enable", "disable"):
            enabled = args.action == "enable"
            res = apply_skill_state(args.name, enabled)
            cfg = load_config(include_env=False)
            cfg.setdefault("skills", {})[args.name] = enabled
            save_config(cfg)
            _print_json(res)
        elif args.action == "reset-defaults":
            cfg = load_config(include_env=False)
            results = []
            for name in sorted(list_skill_states().keys()):
                en = name in RECOMMENDED_SKILLS
                results.append(apply_skill_state(name, en))
                cfg.setdefault("skills", {})[name] = en
            save_config(cfg)
            _print_json({"ok": True, "updated": len(results)})
        return 0
    if args.cmd == "theme":
        cfg = load_config(include_env=False)
        if args.action in ("enable", "disable"):
            en = args.action == "enable"
            cfg["modules"]["theme"]["enabled"] = en
            save_config(cfg)
            _print_json(apply_theme_state(en))
        elif args.action == "variant":
            cfg["modules"]["theme"]["variant"] = args.name
            save_config(cfg)
            _print_json({"ok": True, "variant": args.name})
        return 0
    if args.cmd == "auth":
        if args.action == "status":
            _print_json(redacted_status())
        elif args.action == "login":
            cfg = load_config()
            issuer = args.issuer or cfg["services"].get("oidc_issuer_url", "")
            client_id = args.client_id or cfg["services"].get("oidc_client_id", "")
            _print_json(oidc_pkce_login(issuer, client_id, open_browser=not args.no_browser))
        elif args.action == "set-service":
            tok = sys.stdin.read().strip() if args.token_stdin else ""
            if args.url:
                cfg = load_config(include_env=False)
                url_key = "embed_url" if args.service == "vector" else f"{args.service}_url"
                if url_key in cfg.get("services", {}):
                    cfg["services"][url_key] = args.url.strip().rstrip("/")
                    save_config(cfg)
            _print_json(set_service_credentials(args.service, url=args.url, token=tok))
        return 0
    if args.cmd == "relay":
        if args.set_mode:
            cfg = load_config(include_env=False)
            cfg["modules"]["relay"]["mode"] = args.set_mode
            save_config(cfg)
            _print_json({"ok": True, "relay_mode": args.set_mode})
            return 0
        _print_json(_relay_call(args.target, args.prompt, dry_run=args.dry_run))
        return 0
    if args.cmd == "optimize":
        _print_json(optimize_prompt(args.prompt, force=args.force))
        return 0
    if args.cmd == "ssh":
        if args.action == "hosts":
            _print_json(discover_ssh_hosts())
            return 0
        if args.action == "push-dir":
            res = ssh_push_dir(args.host, args.local_dir, args.remote_dir, timeout_s=args.timeout, approved=args.approved)
            _print_json(res)
            return 0 if res.get("ok") else int(res.get("exit_code") or 1)
        res = ssh_exec(args.host, args.command, timeout_s=args.timeout, approved=args.approved)
        _print_json(res)
        return 0 if res.get("ok") else int(res.get("exit_code") or 1)
    if args.cmd == "mcphub":
        res = call_mcphub_tool(args.tool_name, json.loads(args.args_json or "{}"), timeout_s=args.timeout)
        _print_json(res)
        return 0 if res.get("ok", True) and not res.get("error") else 1
    if args.cmd == "sync-platforms":
        _print_json(sync_platform(args.platform, args.target, dry_run=args.dry_run))
        return 0
    if args.cmd == "sanitize-rules":
        touched = sanitize_dir(args.directory, fix=not args.check)
        _print_json({"touched": touched, "check": args.check})
        return 1 if (args.check and touched) else 0
    if args.cmd == "scrum":
        import scrum_bridge as _sb

        act = args.action
        if act == "list":
            res = _sb.scrum_list(node=args.node)
        elif act == "github-sync":
            res = _sb.scrum_github_sync(node=args.node)
        elif act == "sync-backlog":
            res = _sb.scrum_sync_local_backlog(args.cwd, node=args.node)
        elif act == "claim":
            res = _sb.scrum_claim(args.task_id, args.agent, branch_name=args.branch, node=args.node)
        elif act == "comment":
            res = _sb.scrum_comment(args.task_id, args.body, visibility=args.visibility, kind=args.kind, node=args.node)
        else:
            res = _sb.scrum_complete(args.task_id, status=args.status, pr_url=args.pr_url, branch_name=args.branch, summary=args.summary, node=args.node)
        _print_json(res)
        return 0 if res.get("ok") else 1
    if args.cmd == "hooks":
        from git_hooks_manager import hooks_status, install_repo_hooks

        if args.action == "status":
            _print_json(hooks_status(Path(args.repo)))
            return 0
        res = install_repo_hooks(Path(args.repo), force=args.force)
        _print_json(res)
        return 0 if res.get("ok") else 1
    if args.cmd == "build":
        import build_runner_client as _brc

        act = args.action
        if act == "health":
            res = _brc.health_check()
            _print_json(res)
            return 0 if res.get("ok") else 1
        if act == "list":
            _print_json(_brc.list_jobs())
            return 0
        if act == "status":
            _print_json(_brc.get_job_status(args.job_id))
            return 0
        if act == "logs":
            print(_brc.get_job_logs(args.job_id))
            return 0
        if act == "cancel":
            _print_json(_brc.cancel_job(args.job_id))
            return 0
        if args.no_wait:
            _print_json(_brc.submit_build(args.runner_type, args.build_cmd, cwd=args.cwd, timeout_s=args.timeout))
            return 0
        res = _brc.run_and_wait(
            args.runner_type, args.build_cmd, cwd=args.cwd, timeout_s=args.timeout, download_dir=args.download_dir
        )
        _print_json(res)
        return 0 if res.get("status") == "succeeded" else int(res.get("exit_code") or 1)
    return 1


if __name__ == "__main__":
    try:
        rc = main()
        sys.stdout.flush()
        raise SystemExit(rc)
    except BrokenPipeError:
        from contextlib import suppress

        with suppress(OSError):
            devnull = os.open(os.devnull, os.O_WRONLY)
            os.dup2(devnull, sys.stdout.fileno())
            os.close(devnull)
        raise SystemExit(0) from None

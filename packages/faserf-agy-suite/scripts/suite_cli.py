#!/usr/bin/env python3
"""Unified CLI for FaserF AGY Suite (config, skills, theme, auth, relay, optimizer, ssh, sync)."""

from __future__ import annotations

import argparse
import json
import subprocess
import sys
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPT_DIR))

from auth_manager import (  # noqa: E402
    get_service_token,
    oidc_pkce_login,
    redacted_status,
    set_service_credentials,
)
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
            pass
    return raw


def _print_json(data: Any) -> None:
    print(json.dumps(data, indent=2, ensure_ascii=False))


def _relay_call(target: str, prompt: str, *, dry_run: bool = False) -> dict[str, Any]:
    cfg = load_config()
    if target == "auto":
        target = str(cfg["modules"]["relay"]["mode"])
    if target == "off":
        return {"ok": False, "error": "Relay mode is off. Pass --target omniroute|paseo."}
    if dry_run:
        return {"ok": True, "dry_run": True, "target": target, "prompt_chars": len(prompt)}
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


def _build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="agy-suite", description="FaserF AGY Suite CLI")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("status", help="Show suite health, modules, relay, theme, auth, and skills summary")
    sub.add_parser("health", help="Alias for status")
    sub.add_parser("doctor", help="Run live connectivity checks across all backends")
    sub.add_parser("statusline", help="Compact 1-line status bar for agy CLI settings.json")

    fs_p = sub.add_parser("fswarm", help="Hybrid /fswarm orchestrator (native swarm + fleet)")
    fs_sub = fs_p.add_subparsers(dest="action", required=True)
    fs_sub.add_parser("status")
    fs_sub.add_parser("selftest")
    fs_plan = fs_sub.add_parser("plan")
    fs_plan.add_argument("goal")
    fs_plan.add_argument("--mode", default="")
    fs_plan.add_argument("--repo", default="")
    fs_plan.add_argument("--subtasks-json", default="")
    fs_run = fs_sub.add_parser("run")
    fs_run.add_argument("goal")
    for flag in ("--dry-run", "--approved"):
        fs_run.add_argument(flag, action="store_true")
    for flag in ("--mode", "--repo", "--subtasks-json"):
        fs_run.add_argument(flag, default="")
    fs_run.add_argument("--strict-zero-host", "--no-native-fallback", dest="strict_zero_host", action="store_true")
    fs_run.add_argument("--timeout", type=int, default=None)
    rv_p = sub.add_parser("review", help="Universal 7+2 pillar /swarm-review planner & runner")
    rv_sub = rv_p.add_subparsers(dest="action", required=True)
    for act in ("plan", "run"):
        rp = rv_sub.add_parser(act)
        rp.add_argument("path", nargs="?", default=".")
        rp.add_argument("--pillars", default="all")
        rp.add_argument("--mode", default="autopilot" if act == "plan" else "audit-only")
        rp.add_argument("--fswarm-mode", default="")
        rp.add_argument("--format", choices=("json", "markdown"), default="json")
        if act == "run":
            rp.add_argument("--dry-run", action="store_true")
            rp.add_argument("--timeout", type=int, default=None)
            rp.add_argument("--strict-zero-host", "--no-native-fallback", dest="strict_zero_host", action="store_true")
    rv_pane = rv_sub.add_parser("pane", help="Write Official Swarm UI plan.json for a conversation")
    rv_pane.add_argument("--conv-id", required=True)
    rv_pane.add_argument("--repo", default=".")
    rv_pane.add_argument("--goal", default="")

    sc_p = sub.add_parser("scaffold", help="Opt-out repo-template scaffolding for new repositories")
    sc_sub = sc_p.add_subparsers(dest="action", required=True)
    for act in ("plan", "create"):
        sp = sc_sub.add_parser(act)
        sp.add_argument("name")
        sp.add_argument("--type", dest="repo_type", default="python")
        sp.add_argument("--owner", default="")
        sp.add_argument("--visibility", default="")
        sp.add_argument("--target-dir", default="")
        if act == "create":
            sp.add_argument("--dry-run", action="store_true")

    cfg_p = sub.add_parser("config", help="Read/write config.json")
    cfg_sub = cfg_p.add_subparsers(dest="action", required=True)
    cfg_sub.add_parser("show")
    cfg_get = cfg_sub.add_parser("get")
    cfg_get.add_argument("key")
    cfg_set = cfg_sub.add_parser("set")
    cfg_set.add_argument("key")
    cfg_set.add_argument("value")
    cfg_sub.add_parser("reset")

    sk_p = sub.add_parser("skills", help="List or toggle individual skills")
    sk_sub = sk_p.add_subparsers(dest="action", required=True)
    sk_sub.add_parser("list")
    sk_en = sk_sub.add_parser("enable")
    sk_en.add_argument("name")
    sk_dis = sk_sub.add_parser("disable")
    sk_dis.add_argument("name")
    sk_sub.add_parser("reset-defaults")

    th_p = sub.add_parser("theme", help="Manage opt-out FaserF theme")
    th_sub = th_p.add_subparsers(dest="action", required=True)
    th_sub.add_parser("enable")
    th_sub.add_parser("disable")
    th_var = th_sub.add_parser("variant")
    th_var.add_argument("name", choices=("faserf-dark", "faserf-light", "faserf-oled"))

    au_p = sub.add_parser("auth", help="Manage HA OIDC SSO and service tokens")
    au_sub = au_p.add_subparsers(dest="action", required=True)
    au_sub.add_parser("status")
    au_login = au_sub.add_parser("login")
    au_login.add_argument("--issuer", default="")
    au_login.add_argument("--client-id", default="")
    au_login.add_argument("--no-browser", action="store_true")
    au_set = au_sub.add_parser("set-service")
    au_set.add_argument("service", choices=("mcphub", "omniroute", "paseo", "opencode", "vector"))
    au_set.add_argument("--url", default="")
    au_set.add_argument("--token-stdin", action="store_true")

    rl_p = sub.add_parser("relay", help="Zero-quota OmniRoute/Paseo relay")
    rl_p.add_argument("prompt", nargs="?", default="")
    rl_p.add_argument("--target", choices=("auto", "omniroute", "paseo", "off"), default="auto")
    rl_p.add_argument("--set-mode", choices=("off", "omniroute", "paseo"), default="")
    rl_p.add_argument("--dry-run", action="store_true")

    opt_p = sub.add_parser("optimize", help="Optimize a prompt via OmniRoute auto/smart cascade")
    opt_p.add_argument("prompt")
    opt_p.add_argument("--force", action="store_true")

    ssh_p = sub.add_parser("ssh", help="Direct SSH discovery & execution")
    ssh_sub = ssh_p.add_subparsers(dest="action", required=True)
    ssh_sub.add_parser("hosts")
    ssh_run = ssh_sub.add_parser("exec")
    ssh_run.add_argument("host")
    ssh_run.add_argument("command")
    ssh_run.add_argument("--timeout", type=int, default=None)
    ssh_run.add_argument("--approved", action="store_true")
    ssh_push = ssh_sub.add_parser("push-dir")
    ssh_push.add_argument("host")
    ssh_push.add_argument("local_dir", type=Path)
    ssh_push.add_argument("remote_dir")
    ssh_push.add_argument("--timeout", type=int, default=60)
    ssh_push.add_argument("--approved", action="store_true")

    mh_p = sub.add_parser("mcphub", help="Call MCPHub ($smart) gateway tools")
    mh_c = mh_p.add_subparsers(dest="action", required=True).add_parser("call")
    mh_c.add_argument("tool_name")
    mh_c.add_argument("args_json", nargs="?", default="{}")
    mh_c.add_argument("--timeout", type=int, default=30)

    syn_p = sub.add_parser("sync-platforms", help="Export skills & rules to opencode/paseo/kilo")
    syn_p.add_argument("--platform", choices=("opencode", "paseo", "kilo"), required=True)
    syn_p.add_argument("--target", required=True, type=Path)
    syn_p.add_argument("--dry-run", action="store_true")

    san_p = sub.add_parser("sanitize-rules", help="Sanitize YAML frontmatter in rules directory")
    san_p.add_argument("directory", type=Path)
    san_p.add_argument("--check", action="store_true")

    lg_p = sub.add_parser("logs", help="Inspect, export, or clear unified structured logs")
    lg_sub = lg_p.add_subparsers(dest="action", required=True)
    lg_ls = lg_sub.add_parser("list")
    lg_ls.add_argument("--limit", type=int, default=50)
    lg_ls.add_argument("--origin", default="")
    lg_ls.add_argument("--level", default="")
    lg_ex = lg_sub.add_parser("export")
    lg_ex.add_argument("--limit", type=int, default=100)
    lg_sub.add_parser("clear")

    is_p = sub.add_parser("issues", help="Opt-in GitHub Issue Reporter (gh login, drafts, preview, submit, flush)")
    is_sub = is_p.add_subparsers(dest="action", required=True)
    is_sub.add_parser("status")
    is_sub.add_parser("auth")
    is_sub.add_parser("drafts")
    is_prev = is_sub.add_parser("preview")
    is_prev.add_argument("--error-type", default="SampleError")
    is_prev.add_argument("--message", default="Sample redacted issue preview from suite_cli.py")
    is_subm = is_sub.add_parser("submit")
    is_subm.add_argument("fingerprint")
    is_sub.add_parser("flush")

    return p


def main(argv: list[str] | None = None) -> int:
    # Delegate heavy subcommands directly to existing stdlib CLIs
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    direct = {"stats": "stats_cli.py", "fleet": "fleet_cli.py", "offload": "offload_cli.py"}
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
    if args.cmd == "logs":
        if args.action == "list":
            _print_json(get_recent_logs(limit=args.limit, origin=args.origin, level=args.level))
        elif args.action == "export":
            print(export_logs_jsonl(limit=args.limit))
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
        mode_tag = "DAG" if fs["effective_mode"] == "zero_host_dag" else "HYB"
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
        _print_json(
            {
                "plugin": "faserf-agy-suite",
                "root": str(plugin_root()),
                "config_file": str(config_path()),
                "platform": cfg["platform"],
                "modules": cfg["modules"],
                "skills": {"enabled": sum(skills.values()), "total": len(skills)},
                "themes_active": len(list((plugin_root() / "themes").glob("*.json"))),
                "auth": redacted_status(),
                "ssh_hosts_count": len(discover_ssh_hosts()),
                "tokens_present": {s: bool(get_service_token(s)) for s in ("mcphub", "omniroute", "paseo")},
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

    return 1


if __name__ == "__main__":
    raise SystemExit(main())

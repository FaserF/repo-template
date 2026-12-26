"""Argparse subcommand builder for packages/faserf-agy-suite/scripts/suite_cli.py."""

from __future__ import annotations

import argparse
from pathlib import Path


def build_parser() -> argparse.ArgumentParser:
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
    au_set.add_argument("service", choices=("mcphub", "omniroute", "paseo", "opencode", "agx", "vector"))
    au_set.add_argument("--url", default="")
    au_set.add_argument("--token-stdin", action="store_true")

    rl_p = sub.add_parser("relay", help="Zero-quota OmniRoute/Paseo/AGX relay")
    rl_p.add_argument("prompt", nargs="?", default="")
    rl_p.add_argument("--target", choices=("auto", "omniroute", "paseo", "agx", "off"), default="auto")
    rl_p.add_argument("--set-mode", choices=("off", "omniroute", "paseo", "agx"), default="")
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

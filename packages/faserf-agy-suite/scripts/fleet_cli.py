#!/usr/bin/env python3
"""Pure-stdlib CLI for Antigravity Headless fleet status, routing, A2A, Paseo, and compaction."""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from fleet_client import (  # noqa: E402
    CandidateNode,
    a2a_call,
    a2a_card,
    dispatch_sdk_run,
    env_token,
    fleet_status,
    http_json,
    rank_candidates,
)


def _discover_paseo_hosts() -> list[str]:
    hosts: list[str] = []
    env_url = os.environ.get("PASEO_URL", "").strip().rstrip("/")
    if env_url:
        hosts.append(env_url)
    hosts_file = Path(os.environ.get("PASEO_HOSTS_FILE", "/data/paseo_hosts.json"))
    if hosts_file.is_file():
        try:
            data = json.loads(hosts_file.read_text(encoding="utf-8"))
            items = data if isinstance(data, list) else data.get("hosts", [])
            for item in items:
                u = (item.get("url") if isinstance(item, dict) else str(item)).strip().rstrip("/")
                if u and u not in hosts:
                    hosts.append(u)
        except (OSError, json.JSONDecodeError) as exc:
            print(f"[fleet_cli] warning: failed reading {hosts_file}: {exc}", file=sys.stderr)
    return hosts


def _cmd_status(_args: argparse.Namespace) -> int:
    print(json.dumps({"ok": True, "nodes": fleet_status()}, indent=2))
    return 0


def _cmd_route(args: argparse.Namespace) -> int:
    candidates: list[CandidateNode] = []
    for info in fleet_status():
        hw = info.get("hardware") if isinstance(info.get("hardware"), dict) else {}
        candidates.append(
            CandidateNode(
                name=str(info.get("node") or info.get("name") or info["url"]),
                url=info["url"],
                role=str(info.get("role") or "worker"),
                online=bool(info.get("online")),
                busy=bool(info.get("running") or (info.get("agents_running") or 0) > 0),
                quota_exhausted=not bool(info.get("quota_available", True)),
                ram_free_mb=hw.get("ram_free_mb"),
                cpu_load_pct=hw.get("cpu_load_pct"),
                battery_pct=hw.get("battery_pct"),
                on_battery=bool(hw.get("on_battery")),
                require_approval=bool(info.get("require_approval")),
            )
        )
    ranked = rank_candidates(candidates, args.task)
    eligible = [c for c in ranked if c["eligible"]]
    print(json.dumps({"ok": bool(eligible), "selected": eligible[0] if eligible else None, "candidates": ranked}, indent=2))
    return 0 if eligible else 1


def _cmd_dispatch(args: argparse.Namespace) -> int:
    code, data = dispatch_sdk_run(
        args.url,
        args.prompt,
        timeout=args.timeout,
        model=args.model,
        session_id=args.session,
        cwd=args.cwd,
        allow_busy_fork=args.allow_busy_fork,
        auto_compact_pct=args.auto_compact_pct,
        token=args.token,
    )
    print(json.dumps({"http_status": code, **data}, indent=2))
    return 0 if code < 400 and data.get("ok") else 1


def _cmd_a2a(args: argparse.Namespace) -> int:
    if args.action == "card":
        code, data = a2a_card(args.url, token=args.token)
        print(json.dumps({"http_status": code, **data}, indent=2))
        return 0 if code < 400 else 1
    params = json.loads(args.params) if args.params else {}
    data = a2a_call(args.url, args.method, params, token=args.token, timeout=args.timeout)
    print(json.dumps(data, indent=2))
    return 0


def _cmd_paseo(_args: argparse.Namespace) -> int:
    token = env_token()
    out = []
    for url in _discover_paseo_hosts():
        code, data = http_json(f"{url}/api/health", token=token, timeout=5.0)
        out.append({"url": url, "http_status": code, "ok": code == 200, "data": data})
    print(json.dumps({"ok": True, "hosts": out}, indent=2))
    return 0


def _cmd_compact(args: argparse.Namespace) -> int:
    code, data = http_json(
        f"{args.url.rstrip('/')}/api/sessions/{args.session}/compact",
        method="POST",
        payload={},
        token=args.token or env_token(),
        timeout=30.0,
    )
    print(json.dumps({"http_status": code, **data}, indent=2))
    return 0 if code < 400 else 1


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="fleet_cli", description="Antigravity Headless fleet CLI")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("status").set_defaults(fn=_cmd_status)
    rp = sub.add_parser("route")
    rp.add_argument("task")
    rp.set_defaults(fn=_cmd_route)
    dp = sub.add_parser("dispatch")
    dp.add_argument("--url", required=True)
    dp.add_argument("--prompt", required=True)
    dp.add_argument("--model", default="")
    dp.add_argument("--session", default="")
    dp.add_argument("--cwd", default="")
    dp.add_argument("--token", default="")
    dp.add_argument("--timeout", type=int, default=120)
    dp.add_argument("--allow-busy-fork", action="store_true")
    dp.add_argument("--auto-compact-pct", type=float, default=None)
    dp.set_defaults(fn=_cmd_dispatch)
    ap = sub.add_parser("a2a")
    ap.add_argument("action", choices=("card", "call"))
    ap.add_argument("--url", required=True)
    ap.add_argument("--method", default="agents/status")
    ap.add_argument("--params", default="{}")
    ap.add_argument("--token", default="")
    ap.add_argument("--timeout", type=float, default=20.0)
    ap.set_defaults(fn=_cmd_a2a)
    sub.add_parser("paseo").set_defaults(fn=_cmd_paseo)
    cp = sub.add_parser("compact")
    cp.add_argument("--url", required=True)
    cp.add_argument("--session", required=True)
    cp.add_argument("--token", default="")
    cp.set_defaults(fn=_cmd_compact)
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return int(args.fn(args))


if __name__ == "__main__":
    raise SystemExit(main())

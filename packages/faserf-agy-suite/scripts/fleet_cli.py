#!/usr/bin/env python3
"""Pure-stdlib CLI for Antigravity Headless fleet status, routing, A2A, Paseo, and compaction."""

from __future__ import annotations

import argparse
import json
import os
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from auth_manager import get_service_token  # noqa: E402
from config_store import load_config  # noqa: E402
from fleet_client import (  # noqa: E402
    CandidateNode,
    a2a_card,
    a2a_rpc,
    dispatch_sdk_run,
    env_token,
    fleet_status,
    http_json,
    load_nodes,
    rank_candidates,
)
from paseo_client import paseo_hosts  # noqa: E402

DEFAULT_LOCAL_URL = "http://127.0.0.1:7681"


def _discover_paseo_hosts(cfg: dict[str, Any] | None = None) -> list[str]:
    active_cfg = cfg if cfg is not None else load_config()
    hosts: list[str] = []

    def _add(raw: str) -> None:
        url = raw.strip().rstrip("/")
        if url and url not in hosts:
            hosts.append(url)

    _add(str(active_cfg.get("services", {}).get("paseo_url") or ""))
    _add(os.environ.get("PASEO_URL", ""))
    hosts_file = Path(os.environ.get("PASEO_HOSTS_FILE", "/data/paseo_hosts.json"))
    if hosts_file.is_file():
        try:
            data = json.loads(hosts_file.read_text(encoding="utf-8"))
            items = data if isinstance(data, list) else data.get("hosts", [])
            for item in items:
                raw_url = item.get("url") if isinstance(item, dict) else str(item)
                _add(str(raw_url or ""))
        except (OSError, json.JSONDecodeError) as exc:
            print(f"[fleet_cli] warning: failed reading {hosts_file}: {exc}", file=sys.stderr)
    return hosts


def _cmd_status(_args: argparse.Namespace) -> int:
    print(json.dumps({"ok": True, "nodes": fleet_status()}, indent=2))
    return 0


def _cmd_route(args: argparse.Namespace) -> int:
    meta_by_key: dict[str, dict[str, Any]] = {}
    for entry in load_nodes():
        for key in (entry.get("name"), entry.get("url"), *(entry.get("keywords") or [])):
            tok = str(key or "").strip().lower()
            if tok and tok not in meta_by_key:
                meta_by_key[tok] = entry

    candidates: list[CandidateNode] = []
    for info in fleet_status():
        hw = info.get("hardware") if isinstance(info.get("hardware"), dict) else {}
        node_name = str(info.get("node") or info.get("name") or info.get("url") or "")
        meta = meta_by_key.get(node_name.strip().lower()) or meta_by_key.get(str(info.get("url") or "").strip().lower()) or {}
        caps = info.get("capabilities") or meta.get("capabilities") or ()
        domains = info.get("domains") or meta.get("domains") or ()
        keywords = info.get("keywords") or meta.get("keywords") or ()
        raw_quota = info.get("quota_pct") if info.get("quota_pct") is not None else info.get("gemini_5h_remaining_pct")
        quota_pct = float(raw_quota) if isinstance(raw_quota, (int, float)) else None
        candidates.append(
            CandidateNode(
                name=node_name,
                url=str(info.get("url") or meta.get("url") or ""),
                role=str(info.get("role") or meta.get("role") or "worker"),
                online=bool(info.get("online")),
                busy=bool(info.get("running") or (info.get("agents_running") or 0) > 0),
                quota_exhausted=not bool(info.get("quota_available", True)),
                quota_pct=quota_pct,
                ram_free_mb=hw.get("ram_free_mb"),
                cpu_load_pct=hw.get("cpu_load_pct"),
                battery_pct=hw.get("battery_pct"),
                on_battery=bool(hw.get("on_battery")),
                require_approval=bool(info.get("require_approval") or meta.get("require_approval")),
                capabilities=tuple(str(c) for c in caps if str(c).strip()),
                domains=tuple(str(d).strip().lower() for d in domains if str(d).strip()),
                keywords=tuple(str(k).strip().lower() for k in keywords if str(k).strip()),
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
    return 0 if 0 < code < 400 and data.get("ok") else 1


def _cmd_a2a(args: argparse.Namespace) -> int:
    if args.action == "card":
        code, data = a2a_card(args.url, token=args.token)
    else:
        try:
            params = json.loads(args.params) if args.params else {}
        except json.JSONDecodeError as exc:
            print(json.dumps({"http_status": 0, "ok": False, "error": f"Invalid JSON --params: {exc}"}, indent=2))
            return 1
        code, data = a2a_rpc(args.url, args.method, params, token=args.token, timeout=args.timeout)
    print(json.dumps({"http_status": code, **data}, indent=2))
    return 0 if 0 < code < 400 else 1


def _cmd_paseo(_args: argparse.Namespace) -> int:
    cfg = load_config()
    out: list[dict[str, Any]] = []
    mcphub_payload: Any = None
    mcphub_error = ""
    if str(cfg.get("services", {}).get("mcphub_url") or "").strip():
        try:
            mcphub_payload = paseo_hosts()
        except RuntimeError as exc:
            mcphub_error = str(exc)

    token = get_service_token("paseo") or env_token()
    for url in _discover_paseo_hosts(cfg):
        code, data = http_json(f"{url}/api/health", token=token, timeout=5.0)
        out.append({"url": url, "http_status": code, "ok": code == 200, "transport": "http", "data": data})

    payload: dict[str, Any] = {"ok": True, "hosts": out}
    if mcphub_payload is not None:
        payload["mcphub_hosts"] = mcphub_payload
    if mcphub_error:
        payload["mcphub_error"] = mcphub_error
    print(json.dumps(payload, indent=2))
    return 0


def _cmd_compact(args: argparse.Namespace) -> int:
    code, data = http_json(
        f"{args.url.rstrip('/')}/api/sessions/{args.session}/compact",
        method="POST",
        payload={},
        token=args.token or env_token(),
        timeout=args.timeout,
    )
    print(json.dumps({"http_status": code, **data}, indent=2))
    return 0 if 0 < code < 400 and data.get("ok", True) else 1


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="fleet_cli", description="Antigravity Headless fleet CLI")
    sub = p.add_subparsers(dest="cmd", required=True)
    sub.add_parser("status").set_defaults(fn=_cmd_status)
    rp = sub.add_parser("route")
    rp.add_argument("task")
    rp.set_defaults(fn=_cmd_route)
    dp = sub.add_parser("dispatch")
    dp.add_argument("--url", default=DEFAULT_LOCAL_URL)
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
    ap.add_argument("--url", default=DEFAULT_LOCAL_URL)
    ap.add_argument("--method", default="agents/status")
    ap.add_argument("--params", default="{}")
    ap.add_argument("--token", default="")
    ap.add_argument("--timeout", type=float, default=120.0)
    ap.set_defaults(fn=_cmd_a2a)
    sub.add_parser("paseo").set_defaults(fn=_cmd_paseo)
    cp = sub.add_parser("compact")
    cp.add_argument("--url", default=DEFAULT_LOCAL_URL)
    cp.add_argument("--session", required=True)
    cp.add_argument("--token", default="")
    cp.add_argument("--timeout", type=float, default=95.0)
    cp.set_defaults(fn=_cmd_compact)
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    return int(args.fn(args))


if __name__ == "__main__":
    raise SystemExit(main())

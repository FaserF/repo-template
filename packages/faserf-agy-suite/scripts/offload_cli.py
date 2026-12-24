#!/usr/bin/env python3
"""Unified CLI for OmniRoute, Paseo, OpenCode, and Fleet/A2A offloading."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

from fleet_client import a2a_call, fleet_status
from omniroute_client import chat_completion, summarize_text, triage_text
from paseo_client import (
    opencode_run,
    opencode_status,
    paseo_list,
    paseo_spawn,
    paseo_status,
    paseo_stop,
)


def _read_text_arg(text: str | None, file_path: str | None) -> str:
    if text:
        return text
    if file_path:
        return Path(file_path).read_text(encoding="utf-8", errors="ignore")
    if not sys.stdin.isatty():
        return sys.stdin.read()
    raise RuntimeError("Provide --text, --file, or pipe content on stdin.")


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(prog="offload_cli", description="FaserF AGY unified offload CLI")
    sub = parser.add_subparsers(dest="group", required=True)

    omni = sub.add_parser("omniroute", help="Weak-AI offloading via OmniRoute")
    osub = omni.add_subparsers(dest="cmd", required=True)
    for name in ("ask", "triage", "summarize"):
        p = osub.add_parser(name)
        p.add_argument("--model", default="auto/fast")
        p.add_argument("--text", "--prompt", dest="text", default=None)
        p.add_argument("--file", dest="file", default=None)

    paseo = sub.add_parser("paseo", help="Paseo coding agent orchestration")
    psub = paseo.add_subparsers(dest="cmd", required=True)
    psub.add_parser("list")
    ps = psub.add_parser("spawn")
    ps.add_argument("--repo", required=True)
    ps.add_argument("--prompt", required=True)
    ps.add_argument("--mode", default="coding")
    for name in ("status", "stop"):
        p = psub.add_parser(name)
        p.add_argument("--id", required=True)

    oc = sub.add_parser("opencode", help="OpenCode background session dispatch")
    ocsub = oc.add_subparsers(dest="cmd", required=True)
    ocr = ocsub.add_parser("run")
    ocr.add_argument("--prompt", required=True)
    ocr.add_argument("--directory", default="")
    ocs = ocsub.add_parser("status")
    ocs.add_argument("--id", required=True)

    fl = sub.add_parser("fleet", help="Fleet node status and A2A JSON-RPC 2.0")
    fsub = fl.add_subparsers(dest="cmd", required=True)
    fsub.add_parser("status")
    fa = fsub.add_parser("a2a")
    fa.add_argument("--url", required=True)
    fa.add_argument("--method", required=True)
    fa.add_argument("--params", default="{}")
    return parser


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        if args.group == "omniroute":
            body = _read_text_arg(args.text, args.file)
            if args.cmd == "ask":
                print(chat_completion(body, model=args.model))
            elif args.cmd == "triage":
                print(triage_text(body, model=args.model))
            else:
                print(summarize_text(body, model=args.model))
            return 0
        if args.group == "paseo":
            if args.cmd == "list":
                out = paseo_list()
            elif args.cmd == "spawn":
                out = paseo_spawn(args.repo, args.prompt, mode=args.mode)
            elif args.cmd == "status":
                out = paseo_status(args.id)
            else:
                out = paseo_stop(args.id)
            print(json.dumps(out, indent=2, ensure_ascii=False))
            return 0
        if args.group == "opencode":
            out = opencode_run(args.prompt, directory=args.directory) if args.cmd == "run" else opencode_status(args.id)
            print(json.dumps(out, indent=2, ensure_ascii=False))
            return 0
        if args.group == "fleet":
            if args.cmd == "status":
                out = fleet_status()
            else:
                out = a2a_call(args.url, args.method, json.loads(args.params))
            print(json.dumps(out, indent=2, ensure_ascii=False))
            return 0
    except Exception as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

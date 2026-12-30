#!/usr/bin/env python3
"""Standalone CLI for /autopilot and /quota-burn (delegated from suite_cli.py)."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from autopilot_compact import compact_conversation_when_idle, spawn_idle_compact  # noqa: E402
from autopilot_engine import (  # noqa: E402
    complete_autopilot_wave,
    get_autopilot_status,
    next_autopilot_wave,
    start_autopilot,
    stop_autopilot,
)
from autopilot_state import resolve_conversation_id  # noqa: E402


def _out(data: dict[str, Any]) -> int:
    print(json.dumps(data, indent=2, ensure_ascii=False))
    return 0 if data.get("ok", True) else 1


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="suite_cli.py autopilot", description="Autonomous multi-hour /autopilot & /quota-burn engine")
    sub = p.add_subparsers(dest="action", required=True)

    st = sub.add_parser("start", help="Start an /autopilot session")
    st.add_argument("raw_args", nargs="*", help="Inline duration/focus/flags")
    st.add_argument("--cwd", default=".")
    st.add_argument("--conv-id", default="")
    st.add_argument("--area", action="append", default=[], help="Target feature area/module path (repeatable)")
    st.add_argument("--dry-run", action="store_true")

    dr = sub.add_parser("drain", help="Start a /quota-burn drain session (stops cleanly at floor %%)")
    dr.add_argument("raw_args", nargs="*", help="Inline focus/flags")
    dr.add_argument("--cwd", default=".")
    dr.add_argument("--conv-id", default="")
    dr.add_argument("--area", action="append", default=[], help="Target feature area/module path (repeatable)")
    dr.add_argument("--dry-run", action="store_true")

    nx = sub.add_parser("next", help="Select & sanity-gate next wave")
    nx.add_argument("--cwd", default=".")
    nx.add_argument("--conv-id", default="")

    cw = sub.add_parser("complete-wave", help="Finalize active wave")
    cw.add_argument("--cwd", default=".")
    cw.add_argument("--conv-id", default="")
    cw.add_argument("--outcome", choices=("completed", "failed", "skipped"), default="completed")
    cw.add_argument("--title", default="")
    cw.add_argument("--domain", default="")
    cw.add_argument("--summary", default="")
    cw.add_argument("--lesson", default="")
    cw.add_argument("--issue-key", default="")
    cw.add_argument("--pr-number", type=int, default=0)
    cw.add_argument("--lens-verdict", default="PASS")
    cw.add_argument("--spec-file", default="")
    cw.add_argument("--touched", nargs="*", default=[])
    cw.add_argument("--untracked", nargs="*", default=[])
    cw.add_argument("--pinned", action="store_true")
    cw.add_argument("--input-tokens", type=int, default=0)
    cw.add_argument("--output-tokens", type=int, default=0)
    cw.add_argument("--saved-tokens", type=int, default=None)
    cw.add_argument("--quota-delta-pct", type=float, default=None)
    cw.add_argument("--error-msg", default="")
    cw.add_argument("--problem-type", default="")
    cw.add_argument("--backend", default="")

    su = sub.add_parser("status", help="Show active session status")
    su.add_argument("--cwd", default=".")
    su.add_argument("--conv-id", default="")
    su.add_argument("--verbose", action="store_true")

    sta = sub.add_parser("stats", help="Show unified /autopilot efficiency, errors, tokens & quota stats")
    sta.add_argument("--range", dest="time_range", default="24h", choices=("1h", "24h", "7d", "30d", "all"))
    sta.add_argument("--repo", default="")
    sta.add_argument("--format", dest="fmt", default="table", choices=("table", "json", "markdown"))

    sp = sub.add_parser("stop", help="Stop active session")
    sp.add_argument("--cwd", default=".")
    sp.add_argument("--conv-id", default="")
    sp.add_argument("--reason", default="user_stopped")
    sp.add_argument("--force", action="store_true", help="Allow stopping before the minimum duration window")
    sp.add_argument("--verbose", action="store_true")

    cp = sub.add_parser("compact", help="Compact an agy-headless conversation autonomously")
    cp.add_argument("--conv-id", required=True)
    cp.add_argument("--cwd", default=".")
    cp.add_argument("--preserve", default="")
    cp.add_argument("--resume-autopilot", action="store_true")
    cp.add_argument("--detach", action="store_true")
    cp.add_argument("--dry-run", action="store_true")

    dm = sub.add_parser("daemon", help="Show single-wave loop snapshot for headless cron/supervisor")
    dm.add_argument("--cwd", default=".")
    dm.add_argument("--conv-id", default="")
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    conv_id = resolve_conversation_id(getattr(args, "conv_id", ""))
    if args.action == "start":
        area_tokens = " ".join(f"area:{a}" for a in (args.area or []) if str(a).strip())
        combined = " ".join(x for x in (area_tokens, " ".join(args.raw_args)) if x)
        return _out(start_autopilot(args.cwd, combined, conversation_id=conv_id, dry_run=args.dry_run))
    if args.action == "drain":
        area_tokens = " ".join(f"area:{a}" for a in (args.area or []) if str(a).strip())
        combined = " ".join(x for x in ("/quota-burn", area_tokens, " ".join(args.raw_args)) if x)
        return _out(start_autopilot(args.cwd, combined, conversation_id=conv_id, dry_run=args.dry_run))
    if args.action == "next":
        return _out(next_autopilot_wave(args.cwd, conversation_id=conv_id))
    if args.action == "complete-wave":
        spec = Path(args.spec_file).read_text(encoding="utf-8") if args.spec_file and Path(args.spec_file).is_file() else ""
        payload = {
            "outcome": args.outcome,
            "title": args.title,
            "domain": args.domain,
            "summary": args.summary,
            "lesson": args.lesson,
            "issue_key": args.issue_key,
            "pr_number": args.pr_number or None,
            "lens_verdict": args.lens_verdict,
            "design_spec_md": spec,
            "touched_files": list(args.touched or []),
            "untracked_files": list(args.untracked or []),
            "pinned": bool(args.pinned),
            "input_tokens": int(args.input_tokens or 0),
            "output_tokens": int(args.output_tokens or 0),
            "saved_tokens": args.saved_tokens,
            "quota_delta_pct": None if args.quota_delta_pct is None else float(args.quota_delta_pct),
            "error_msg": args.error_msg,
            "problem_type": args.problem_type,
            "backend": args.backend,
        }
        return _out(complete_autopilot_wave(args.cwd, payload, conversation_id=conv_id))
    if args.action == "status":
        return _out(get_autopilot_status(args.cwd, verbose=bool(args.verbose), conversation_id=conv_id))
    if args.action == "stats":
        from stats_cli import format_markdown, format_table
        from stats_engine import compute_stats

        st = compute_stats(time_range=args.time_range, view="autopilot", category="autopilot", repo=args.repo, include_external=False)
        if args.fmt == "json":
            return _out(st)
        print(format_markdown(st) if args.fmt == "markdown" else format_table(st, view="autopilot"))
        return 0
    if args.action == "stop":
        return _out(stop_autopilot(args.cwd, reason=args.reason, force=bool(args.force), verbose=bool(args.verbose), conversation_id=conv_id))
    if args.action == "compact":
        if args.detach and not args.dry_run:
            return _out(spawn_idle_compact(args.conv_id, preserve_text=args.preserve, resume_autopilot=args.resume_autopilot, cwd=args.cwd))
        return _out(compact_conversation_when_idle(args.conv_id, preserve_text=args.preserve, resume_autopilot=args.resume_autopilot, cwd=args.cwd, wait_timeout_s=0 if args.dry_run else 180, dry_run=args.dry_run))
    if args.action == "daemon":
        st = get_autopilot_status(args.cwd, conversation_id=conv_id)
        if not st.get("active"):
            return _out({"ok": True, "action": "idle", "status": st})
        return _out(next_autopilot_wave(args.cwd, conversation_id=conv_id))
    return 1


if __name__ == "__main__":
    raise SystemExit(main())

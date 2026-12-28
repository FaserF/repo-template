#!/usr/bin/env python3
"""CLI for FaserF AGY Suite statistics, savings, swarm errors, efficiency & tuning."""

from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from stats_engine import apply_tuning_suggestion, compute_stats  # noqa: E402
from telemetry_pg_sync import sync_to_postgres  # noqa: E402
from telemetry_store import backfill_from_legacy, reset_telemetry  # noqa: E402


def _fmt_tok(n: int) -> str:
    if n >= 1_000_000:
        return f"{n / 1_000_000:.2f}M"
    if n >= 1_000:
        return f"{n / 1_000:.1f}k"
    return str(int(n))


def _bar(pct: float, width: int = 10) -> str:
    filled = max(0, min(width, round((max(0.0, min(100.0, pct)) / 100.0) * width)))
    return ("█" * filled) + ("░" * (width - filled))


def _fmt_ms(ms: int) -> str:
    if ms >= 1000:
        return f"{ms / 1000:.1f}s"
    return f"{int(ms)}ms"


def format_table(stats: dict[str, Any], *, view: str = "all") -> str:
    """Format stats dict as compact human-readable terminal tables."""
    f = stats["filters"]
    sav = stats["savings"]
    fs = sav["fswarm_vs_swarm"]
    err = stats["errors"]
    eff = stats["efficiency"]
    comp = eff["components"]
    tot = sav["totals"]
    lines: list[str] = []
    hdr_filters = [f"range={f['range']}"] + [f"{k}={f[k]}" for k in ("category", "backend", "status", "problem_type", "repo", "mode") if f.get(k)]
    lines.append(f"faserf-agy-suite · stats ({', '.join(hdr_filters)})")
    lines.append("─" * 72)

    if view in ("all", "efficiency"):
        lines.append(f"  Efficiency   {eff['score']:3d}/100 ({eff['grade']})  {_bar(eff['score'])}   Events: {eff['summary']['total_events']}  Wasted: {_fmt_ms(eff['summary']['total_wasted_ms'])} ({eff['summary']['wasted_time_pct']:.1f}%)")
        lines.append(f"  Breakdown    1st-Try {comp['first_attempt_success_pct']:.1f}% | Offload {comp['offload_pct']:.1f}% | TimeEff {comp['time_efficiency_pct']:.1f}% | LowLeak {comp['low_leak_pct']:.1f}%")
    if view in ("all", "savings", "compare"):
        q_str = f" (~{tot['est_quota_pct_saved']:.1f}% quota)" if tot.get("est_quota_pct_saved") is not None else ""
        lines.append(f"  Total Saved  ~{_fmt_tok(tot['total_saved_tokens'])} tokens  Est. ${tot['total_saved_usd']:.2f}{q_str}")
        lines.append(f"  fswarm vs swarm: {fs['fswarm_external_ok']}/{fs['fswarm_total_tasks']} offloaded ({fs['offload_pct']:.1f}%) | saved ~{_fmt_tok(fs['fswarm_saved_tokens'])} (${fs['fswarm_saved_usd']:.2f}) | short-clean: {fs.get('fswarm_short_clean_count', 0)}")
        lines.append(f"    Transcripts: {fs.get('native_swarm_only_calls', 0)} swarm + {fs.get('subagent_calls', 0)} subagent ({fs['native_swarm_workers']} workers, {_fmt_tok(fs['native_swarm_tokens'])} tok, ${fs['native_swarm_usd']:.2f})")
        lines.append(f"    Note: {fs['comparison_note']}")
        src = sav["by_source"]
        opt = src["optimizer"]
        tkr = src["tokrim"]
        ctui = src["context_tui"]
        lines.append("  Other Savings:")
        lines.append(f"    optimizer     {opt['optimized']:4d} ok / {opt.get('rejected_no_gain', 0)} rej / {opt['failed']} fail  ~{_fmt_tok(opt['saved_tokens']):>7} tok ({_fmt_ms(opt.get('total_elapsed_ms', 0))}, net {opt.get('net_char_tokens', 0):+d})")
        lines.append(f"    relay/offload {src['relay_offload']['ok']:4d} ok / {src['relay_offload']['events']} total  ~{_fmt_tok(src['relay_offload']['saved_tokens']):>7} tok")
        lines.append(f"    vector_memory {src['vector_memory']['hits']:4d} hits / {src['vector_memory']['nudges']} nudges ~{_fmt_tok(src['vector_memory']['saved_tokens']):>7} tok")
        ap_s = src.get("autopilot") or {}
        if ap_s.get("events"):
            lines.append(f"    autopilot     {ap_s.get('waves_ok', 0):4d} waves ok / {ap_s.get('events', 0)} ev ~{_fmt_tok(ap_s.get('saved_tokens', 0)):>7} tok")
        if tkr.get("available"):
            lines.append(f"    tokrim        {tkr['runs']:4d} runs ({tkr['saved_pct']}% cut)  ~{_fmt_tok(tkr['est_tokens_saved']):>7} tok (${tkr['est_usd_saved']:.2f})")
        if ctui.get("available"):
            lines.append(f"    context-tui   {ctui['sessions_count']:4d} sess (cave+ho)  ~{_fmt_tok(ctui['est_tokens_saved']):>7} tok (${ctui['est_usd_saved']:.2f})")
        pg = stats.get("pg_sync") or {}
        if pg:
            lines.append(f"  PG Sync: {pg.get('status', 'unknown')} ({pg.get('unsynced_count', 0)} unsynced)")

    ap = stats.get("autopilot") or {}
    if view in ("all", "autopilot") and (ap.get("total_events") or view == "autopilot"):
        aw, asa, aa, at, aq = ap.get("waves", {}), ap.get("sanity", {}), ap.get("actions", {}), ap.get("tokens", {}), ap.get("quota", {})
        if view != "autopilot":
            lines.append("─" * 72)
        lines.append(f"  Autopilot    {ap.get('efficiency_score', 0):3d}/100 ({ap.get('grade', 'N/A')})  {_bar(ap.get('efficiency_score', 0))}   Waves: {aw.get('completed', 0)} ok / {aw.get('failed', 0)} fail / {aw.get('skipped', 0)} skip")
        lines.append(f"    Sanity: {asa.get('approved', 0)} ok / {asa.get('rejected', 0)} rej (avg {asa.get('avg_score', 0.0):.2f}) | Deploy: {aa.get('dev_deploy_ok', 0)} ok / {aa.get('dev_deploy_fail', 0)} fail | Merge: {aa.get('automerged', 0)} | Prop: {aa.get('proposals_created', 0)} | RB: {aa.get('rollbacks', 0)}")
        lines.append(f"    Tokens: in {_fmt_tok(at.get('input_tokens', 0))} / out {_fmt_tok(at.get('output_tokens', 0))} / saved ~{_fmt_tok(at.get('saved_tokens', 0))} (${at.get('saved_usd', 0.0):.2f}) | Quota burn: {aq.get('total_burn_pct', 0.0):.1f}%")
    if view in ("all", "backends", "efficiency"):
        lines.append("─" * 72)
        lines.append("  Backend        Calls   OK  Fail  1st%    Avg    p95  Wasted  Health")
        for b in eff["backends"] or []:
            lines.append(
                f"  {b['backend']:<13} {b['calls']:5d} {b['ok']:4d} {b['fail']:5d} "
                f"{b['first_try_pct']:5.1f} {_fmt_ms(b['avg_ms']):>6} {_fmt_ms(b['p95_ms']):>6} {_fmt_ms(b['wasted_ms']):>7}  {b['health']}"
            )
        if not eff["backends"]:
            lines.append("  (no backend dispatch events in window)")

    if view in ("all", "errors"):
        lines.append("─" * 72)
        lines.append(f"  Problems: {err['total_problems']} total  |  Wasted time: {_fmt_ms(err['total_wasted_ms'])}")
        for row in err["by_backend_and_type"][:10]:
            sample = f" · {row['sample_error'][:60]}" if row.get("sample_error") else ""
            lines.append(f"  {row['count']:3d}x [{row['backend']}] {row['problem_type']} ({_fmt_ms(row['wasted_ms'])}){sample}")
        if not err["by_backend_and_type"]:
            lines.append("  (no problems recorded in window)")

    if view in ("all", "efficiency") and (eff["insights"] or eff["tuning_suggestions"]):
        lines.append("─" * 72)
        for ins in eff["insights"][:5]:
            lines.append(f"  [{ins['severity'].upper()}] {ins['title']} — {ins['detail']}")
        for sug in eff["tuning_suggestions"][:5]:
            lines.append(f"  [TUNE:{sug['id']}] {sug['title']} ({sug['reason']})")
    return "\n".join(lines)


def format_markdown(stats: dict[str, Any]) -> str:
    """Format stats dict as concise Markdown summary."""
    f = stats["filters"]
    sav = stats["savings"]
    fs = sav["fswarm_vs_swarm"]
    eff = stats["efficiency"]
    err = stats["errors"]
    lines = [
        f"### FaserF AGY Suite Stats (`{f['range']}`)",
        "",
        f"- **Efficiency:** `{eff['score']}/100 ({eff['grade']})` · Wasted `{_fmt_ms(eff['summary']['total_wasted_ms'])}` (`{eff['summary']['wasted_time_pct']:.1f}%`)",
        f"- **Total Saved:** `~{_fmt_tok(sav['totals']['total_saved_tokens'])} tokens` (`${sav['totals']['total_saved_usd']:.2f}`)",
        f"- **fswarm vs. swarm:** `{fs['fswarm_external_ok']}/{fs['fswarm_total_tasks']}` offloaded (`{fs['offload_pct']:.1f}%`, short-clean `{fs.get('fswarm_short_clean_count', 0)}`), transcripts: `{fs.get('native_swarm_only_calls', 0)}` swarm + `{fs.get('subagent_calls', 0)}` subagent (`{_fmt_tok(fs['native_swarm_tokens'])}` tok)",
        f"- **PG Sync:** `{(stats.get('pg_sync') or {}).get('status', 'unknown')}` (`{(stats.get('pg_sync') or {}).get('unsynced_count', 0)}` unsynced)",
        f"- **Problems:** `{err['total_problems']}` ({', '.join(f'{x['problem_type']}:{x['count']}' for x in err['by_type'][:5]) or 'none'})",
        "",
        "| Backend | Calls | OK | Fail | 1st% | Avg | p95 | Wasted | Health |",
        "| --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | --- |",
    ]
    for b in eff["backends"]:
        lines.append(f"| `{b['backend']}` | {b['calls']} | {b['ok']} | {b['fail']} | {b['first_try_pct']:.1f}% | {_fmt_ms(b['avg_ms'])} | {_fmt_ms(b['p95_ms'])} | {_fmt_ms(b['wasted_ms'])} | `{b['health']}` |")
    if eff["tuning_suggestions"]:
        lines.append("")
        lines.append("**Tuning Suggestions:** " + "; ".join(f"`{s['id']}` ({s['title']})" for s in eff["tuning_suggestions"]))
    ap = stats.get("autopilot") or {}
    if ap.get("total_events"):
        aw, asa, aa, at = ap.get("waves", {}), ap.get("sanity", {}), ap.get("actions", {}), ap.get("tokens", {})
        lines.extend([
            "",
            f"- **Autopilot:** `{ap.get('efficiency_score', 0)}/100 ({ap.get('grade', 'N/A')})` · Waves `{aw.get('completed', 0)}` ok / `{aw.get('failed', 0)}` fail / `{aw.get('skipped', 0)}` skip · Sanity `{asa.get('approved', 0)}/{asa.get('rejected', 0)}` (ok/rej) · RB `{aa.get('rollbacks', 0)}` · Merge `{aa.get('automerged', 0)}` · Saved `~{_fmt_tok(at.get('saved_tokens', 0))}` tok",
        ])
    return "\n".join(lines)


def _add_filter_args(p: argparse.ArgumentParser) -> None:
    p.add_argument("--range", dest="time_range", default="24h", choices=("1h", "24h", "7d", "30d", "all"))
    p.add_argument("--view", default="all", choices=("all", "savings", "errors", "efficiency", "backends", "compare", "autopilot"))
    p.add_argument("--backend", default="")
    p.add_argument("--category", default="")
    p.add_argument("--status", default="")
    p.add_argument("--problem-type", default="")
    p.add_argument("--repo", default="")
    p.add_argument("--mode", default="")
    p.add_argument("--no-external", action="store_true")
    p.add_argument("--format", dest="fmt", default="table", choices=("table", "json", "markdown"))


def main(argv: list[str] | None = None) -> int:
    raw = list(sys.argv[1:] if argv is None else argv)
    # Support direct flags (`stats --range 7d`) as well as subcommands (`stats sync`).
    if raw and raw[0] in ("sync", "backfill", "tune", "reset"):
        sub_cmd, rest = raw[0], raw[1:]
        p = argparse.ArgumentParser(prog=f"stats {sub_cmd}")
        if sub_cmd == "sync":
            p.parse_args(rest)
            res = sync_to_postgres()
            print(json.dumps(res, indent=2, ensure_ascii=False))
            return 0 if res.get("ok") else 1
        if sub_cmd == "backfill":
            p.add_argument("--force", action="store_true")
            ns = p.parse_args(rest)
            print(json.dumps(backfill_from_legacy(force=ns.force), indent=2, ensure_ascii=False))
            return 0
        if sub_cmd == "tune":
            p.add_argument("--range", dest="time_range", default="7d", choices=("1h", "24h", "7d", "30d", "all"))
            p.add_argument("--apply", dest="apply_id", nargs="?", const="__all__", default="")
            ns = p.parse_args(rest)
            st = compute_stats(time_range=ns.time_range, include_external=False)
            sugs = st["efficiency"]["tuning_suggestions"]
            if not ns.apply_id:
                print(json.dumps({"tuning_suggestions": sugs}, indent=2, ensure_ascii=False))
                return 0
            targets = [s["id"] for s in sugs if s.get("safe_auto")] if ns.apply_id == "__all__" else [ns.apply_id]
            applied = [apply_tuning_suggestion(tid, time_range=ns.time_range) for tid in targets]
            print(json.dumps({"applied": applied}, indent=2, ensure_ascii=False))
            return 0 if all(a.get("ok") for a in applied) else 1
        p.add_argument("--yes", action="store_true")
        ns = p.parse_args(rest)
        if not ns.yes:
            print(json.dumps({"ok": False, "error": "Pass --yes to delete telemetry events."}))
            return 1
        print(json.dumps(reset_telemetry(), indent=2, ensure_ascii=False))
        return 0

    p = argparse.ArgumentParser(prog="stats", description="FaserF AGY Suite statistics & efficiency")
    _add_filter_args(p)
    ns = p.parse_args(raw)
    st = compute_stats(
        time_range=ns.time_range, view=ns.view, backend=ns.backend, category=ns.category,
        status=ns.status, problem_type=ns.problem_type, repo=ns.repo, mode=ns.mode,
        include_external=False if ns.no_external else None,
    )
    if ns.fmt == "json":
        print(json.dumps(st, indent=2, ensure_ascii=False))
    elif ns.fmt == "markdown":
        print(format_markdown(st))
    else:
        print(format_table(st, view=ns.view))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

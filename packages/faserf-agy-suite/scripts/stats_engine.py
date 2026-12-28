#!/usr/bin/env python3
"""Statistics, savings, error-grouping, efficiency scoring & tuning engine."""

from __future__ import annotations

import json
import math
from collections import Counter, defaultdict
from typing import Any

from autopilot_telemetry import compute_autopilot_stats
from config_store import load_config, save_config, set_dotted_value
from telemetry_sources import (
    normalize_range,
    range_to_since_ts,
    read_context_tui_stats,
    read_native_swarm_transcripts,
    read_tokrim_stats,
)
from telemetry_store import backfill_from_legacy, list_distinct_filters, query_events

_EXTERNAL_BACKENDS = frozenset({"agx", "omniroute", "paseo", "hermes", "remote_a2a"})


def _percentile(values: list[int], pct: float) -> int:
    if not values:
        return 0
    s = sorted(values)
    idx = min(len(s) - 1, max(0, int(math.ceil((pct / 100.0) * len(s))) - 1))
    return int(s[idx])


def _grade(score: int) -> str:
    if score >= 90:
        return "A"
    if score >= 80:
        return "B"
    if score >= 65:
        return "C"
    if score >= 50:
        return "D"
    return "F"


def _fmt_tok(n: int) -> str:
    if n >= 1_000_000:
        return f"{n / 1_000_000:.1f}M"
    if n >= 1_000:
        return f"{n / 1_000:.0f}k"
    return str(max(0, int(n)))


def _compute_savings(
    events: list[dict[str, Any]],
    time_range: str,
    since_ts: int | None,
    *,
    include_external: bool,
    in_rate: float,
    out_rate: float,
) -> dict[str, Any]:
    fs_evs = [e for e in events if e["category"] in ("fswarm", "swarm_review")]
    fs_dispatch = [e for e in fs_evs if e["action"] == "dispatch"]
    fs_native = [e for e in fs_evs if e["action"] == "native_plan"]
    fs_ext_ok = [e for e in fs_dispatch if e["ok"] and e["backend"] in _EXTERNAL_BACKENDS]
    fs_local_fb = [e for e in fs_dispatch if e["status"] == "fallback" or e["problem_type"] == "local_fallback_leak"]
    fs_failed = [e for e in fs_dispatch if not e["ok"] and e not in fs_local_fb]
    fs_total = len(fs_dispatch) + len(fs_native)
    offload_pct = round((len(fs_ext_ok) / fs_total) * 100.0, 1) if fs_total else 0.0
    fs_saved_tok = sum(int(e["saved_tokens"]) for e in fs_ext_ok)
    fs_saved_usd = round(sum(float(e["saved_usd"]) for e in fs_ext_ok), 4)
    fs_exact_cnt = sum(1 for e in fs_ext_ok if not e["is_estimated"])
    fs_est_cnt = sum(1 for e in fs_ext_ok if e["is_estimated"])
    fs_short_clean = 0
    for e in fs_ext_ok:
        try:
            if json.loads(str(e.get("meta_json") or "{}")).get("short_clean"):
                fs_short_clean += 1
        except (ValueError, TypeError):
            continue

    opt_evs = [e for e in events if e["category"] == "optimizer"]
    opt_ok = [e for e in opt_evs if e["ok"] and e["action"] == "optimize" and e["status"] == "ok"]
    opt_rejected = [e for e in opt_evs if e["status"] == "skipped_no_gain"]
    opt_failed = [e for e in opt_evs if not e["ok"]]
    opt_saved_tok = sum(int(e["saved_tokens"]) for e in opt_ok)
    opt_saved_usd = round(sum(float(e["saved_usd"]) for e in opt_ok), 4)
    opt_elapsed_ms = sum(int(e["elapsed_ms"] or 0) for e in opt_evs)
    opt_wasted_ms = sum(int(e["wasted_ms"] or 0) for e in opt_evs)
    opt_in_tok = sum(int(e["input_tokens"] or 0) for e in opt_evs)
    opt_out_tok = sum(int(e["output_tokens"] or 0) for e in opt_evs)

    rel_evs = [e for e in events if e["category"] in ("relay", "offload")]
    rel_ok = [e for e in rel_evs if e["ok"]]
    rel_saved_tok = sum(int(e["saved_tokens"]) for e in rel_ok)
    rel_saved_usd = round(sum(float(e["saved_usd"]) for e in rel_ok), 4)

    vec_evs = [e for e in events if e["category"] == "vector"]
    vec_hits = [e for e in vec_evs if e["action"] in ("inject", "search_hit")]
    vec_nudges = [e for e in vec_evs if e["action"] == "nudge"]
    vec_saved_tok = sum(int(e["saved_tokens"]) for e in vec_hits)
    vec_saved_usd = round(sum(float(e["saved_usd"]) for e in vec_hits), 4)
    ap_evs = [e for e in events if e["category"] == "autopilot"]
    ap_waves = [e for e in ap_evs if e["action"] == "wave_complete" and e["ok"]]
    ap_saved_tok = sum(int(e["saved_tokens"]) for e in ap_waves)
    ap_saved_usd = round(sum(float(e["saved_usd"]) for e in ap_waves), 4)
    ap_in_tok = sum(int(e["input_tokens"] or 0) for e in ap_evs)
    ap_out_tok = sum(int(e["output_tokens"] or 0) for e in ap_evs)
    ap_exact = sum(1 for e in ap_waves if not e["is_estimated"])

    tokrim = read_tokrim_stats(time_range) if include_external else {"available": False, "reason": "skipped"}
    ctui = read_context_tui_stats(since_ts) if include_external else {"available": False, "reason": "skipped"}
    native_tr = (
        read_native_swarm_transcripts(since_ts, usd_per_1m_input=in_rate, usd_per_1m_output=out_rate)
        if include_external
        else {"available": False, "reason": "skipped", "calls": 0, "workers_spawned": 0, "total_tokens": 0, "est_usd": 0.0}
    )

    tkr_tok = int(tokrim.get("est_tokens_saved") or 0) if tokrim.get("available") else 0
    tkr_usd = float(tokrim.get("est_usd_saved") or 0.0) if tokrim.get("available") else 0.0
    ctui_tok = int(ctui.get("est_tokens_saved") or 0) if ctui.get("available") else 0
    ctui_usd = float(ctui.get("est_usd_saved") or 0.0) if ctui.get("available") else 0.0

    total_saved_tok = fs_saved_tok + opt_saved_tok + rel_saved_tok + vec_saved_tok + ap_saved_tok + tkr_tok + ctui_tok
    total_saved_usd = round(fs_saved_usd + opt_saved_usd + rel_saved_usd + vec_saved_usd + ap_saved_usd + tkr_usd + ctui_usd, 4)
    base_tok = int(ctui.get("total_tokens") or 0) if ctui.get("available") else 0
    quota_pct = round((total_saved_tok / (total_saved_tok + base_tok)) * 100.0, 1) if (base_tok > 0 and total_saved_tok > 0) else None

    return {
        "fswarm_vs_swarm": {
            "fswarm_total_tasks": fs_total,
            "fswarm_external_ok": len(fs_ext_ok),
            "fswarm_native_tasks": len(fs_native),
            "fswarm_local_fallbacks": len(fs_local_fb),
            "fswarm_failed": len(fs_failed),
            "offload_pct": offload_pct,
            "fswarm_saved_tokens": fs_saved_tok,
            "fswarm_saved_usd": fs_saved_usd,
            "fswarm_exact_tokens_count": fs_exact_cnt,
            "fswarm_estimated_count": fs_est_cnt,
            "fswarm_short_clean_count": fs_short_clean,
            "native_swarm_available": bool(native_tr.get("available")),
            "native_swarm_transcript_calls": int(native_tr.get("calls") or 0),
            "native_swarm_only_calls": int(native_tr.get("native_swarm_calls") or 0),
            "subagent_calls": int(native_tr.get("subagent_calls") or 0),
            "native_swarm_workers": int(native_tr.get("workers_spawned") or 0),
            "native_swarm_tokens": int(native_tr.get("total_tokens") or 0),
            "native_swarm_usd": float(native_tr.get("est_usd") or 0.0),
            "comparison_note": (
                f"{fs_exact_cnt} exact / {fs_est_cnt} est. · {fs_short_clean} short-clean · USD blends suite rates & tokrim CLI"
                if fs_ext_ok
                else "No successful external /fswarm tasks in selected window"
            ),
        },
        "by_source": {
            "fswarm": {"events": len(fs_ext_ok), "short_clean": fs_short_clean, "saved_tokens": fs_saved_tok, "saved_usd": fs_saved_usd, "estimated": fs_exact_cnt == 0 and fs_est_cnt > 0},
            "optimizer": {
                "events": len(opt_evs), "optimized": len(opt_ok), "rejected_no_gain": len(opt_rejected),
                "failed": len(opt_failed), "saved_tokens": opt_saved_tok, "saved_usd": opt_saved_usd,
                "total_elapsed_ms": opt_elapsed_ms, "wasted_ms": opt_wasted_ms,
                "avg_ms": int(opt_elapsed_ms / len(opt_evs)) if opt_evs else 0,
                "input_tokens": opt_in_tok, "output_tokens": opt_out_tok,
                "net_char_tokens": opt_in_tok - opt_out_tok,
                "roi_positive": opt_saved_tok > 0 and opt_wasted_ms < opt_elapsed_ms,
            },
            "relay_offload": {"events": len(rel_evs), "ok": len(rel_ok), "saved_tokens": rel_saved_tok, "saved_usd": rel_saved_usd},
            "vector_memory": {"hits": len(vec_hits), "nudges": len(vec_nudges), "saved_tokens": vec_saved_tok, "saved_usd": vec_saved_usd},
            "autopilot": {"events": len(ap_evs), "waves_ok": len(ap_waves), "input_tokens": ap_in_tok, "output_tokens": ap_out_tok, "saved_tokens": ap_saved_tok, "saved_usd": ap_saved_usd, "estimated": ap_exact == 0 and bool(ap_waves)},
            "tokrim": tokrim,
            "context_tui": ctui,
        },
        "totals": {
            "total_saved_tokens": total_saved_tok,
            "total_saved_usd": total_saved_usd,
            "est_quota_pct_saved": quota_pct,
        },
    }


def _compute_errors(events: list[dict[str, Any]]) -> dict[str, Any]:
    problems = [e for e in events if not e["ok"] or e["status"] in ("approval_blocked", "circuit_open", "cooldown", "budget_exhausted", "fallback", "timeout")]
    by_type: Counter[str] = Counter()
    grouped: dict[tuple[str, str], dict[str, Any]] = {}
    total_wasted = 0
    for ev in problems:
        ptype = str(ev.get("problem_type") or ev.get("status") or "error")
        backend = str(ev.get("backend") or ev.get("category") or "unknown")
        wasted = int(ev.get("wasted_ms") or ev.get("elapsed_ms") or 0)
        total_wasted += wasted
        by_type[ptype] += 1
        key = (backend, ptype)
        g = grouped.setdefault(key, {"backend": backend, "problem_type": ptype, "count": 0, "wasted_ms": 0, "last_ts": 0, "sample_error": ""})
        g["count"] += 1
        g["wasted_ms"] += wasted
        if int(ev["ts"]) >= g["last_ts"]:
            g["last_ts"] = int(ev["ts"])
            if ev.get("error_msg"):
                g["sample_error"] = str(ev["error_msg"])[:180]
    rows = sorted(grouped.values(), key=lambda x: (x["count"], x["wasted_ms"]), reverse=True)
    recent = [
        {
            "ts": int(e["ts"]),
            "category": e["category"],
            "backend": e["backend"],
            "status": e["status"],
            "problem_type": e["problem_type"],
            "task_id": e["task_id"],
            "wasted_ms": int(e["wasted_ms"] or 0),
            "error_msg": str(e["error_msg"] or "")[:200],
        }
        for e in problems[:15]
    ]
    return {
        "total_problems": len(problems),
        "total_wasted_ms": total_wasted,
        "by_type": [{"problem_type": k, "count": v} for k, v in by_type.most_common()],
        "by_backend_and_type": rows,
        "recent_failures": recent,
    }


def _compute_efficiency(
    events: list[dict[str, Any]],
    savings: dict[str, Any],
    cfg: dict[str, Any],
) -> dict[str, Any]:
    dispatch = [e for e in events if e["action"] in ("dispatch", "legacy_log_error")]
    measured_events = [e for e in events if e["action"] != "legacy_log_error"]
    unmeasured_err_cnt = sum(1 for e in events if e["action"] == "legacy_log_error" and int(e["elapsed_ms"] or 0) == 0 and int(e["wasted_ms"] or 0) == 0)
    total_events = len(events)
    total_elapsed = sum(int(e["elapsed_ms"] or 0) for e in measured_events)
    total_wasted = sum(int(e["wasted_ms"] or 0) for e in measured_events)
    wasted_pct = round((total_wasted / total_elapsed) * 100.0, 1) if total_elapsed > 0 else 0.0
    retries = sum(max(0, int(e["attempts_count"] or 1) - 1) for e in dispatch)
    local_leaks = sum(1 for e in dispatch if e["status"] == "fallback" or e["problem_type"] == "local_fallback_leak")
    first_try_ok_cnt = sum(1 for e in dispatch if e["ok"] and e["first_try_ok"])
    first_try_pct = round((first_try_ok_cnt / len(dispatch)) * 100.0, 1) if dispatch else 100.0
    offload_pct = float(savings["fswarm_vs_swarm"]["offload_pct"])
    unmeasured_penalty = min(35.0, unmeasured_err_cnt * 1.5)
    time_eff_pct = round(max(0.0, 100.0 - wasted_pct - unmeasured_penalty), 1)
    low_leak_pct = round(max(0.0, 100.0 - (local_leaks / max(1, len(dispatch))) * 100.0), 1) if dispatch else 100.0
    score = round(0.30 * first_try_pct + 0.25 * offload_pct + 0.25 * time_eff_pct + 0.20 * low_leak_pct)
    score = max(0, min(100, int(score)))

    by_be: dict[str, list[dict[str, Any]]] = defaultdict(list)
    for ev in dispatch:
        if ev.get("backend"):
            by_be[str(ev["backend"])].append(ev)
    backends: list[dict[str, Any]] = []
    for be, items in by_be.items():
        calls = len(items)
        ok_cnt = sum(1 for x in items if x["ok"])
        fail_cnt = calls - ok_cnt
        ft_cnt = sum(1 for x in items if x["ok"] and x["first_try_ok"])
        lats = [int(x["elapsed_ms"] or 0) for x in items if int(x["elapsed_ms"] or 0) > 0]
        w_ms = sum(int(x["wasted_ms"] or 0) for x in items)
        skips = sum(1 for x in items if x["status"] in ("circuit_open", "cooldown", "budget_exhausted"))
        timeouts = sum(1 for x in items if x["problem_type"] == "timeout" or x["status"] == "timeout")
        succ_pct = round((ok_cnt / calls) * 100.0, 1) if calls else 0.0
        health = "healthy" if succ_pct >= 80 else ("degraded" if succ_pct >= 40 else "failing")
        backends.append({
            "backend": be,
            "calls": calls,
            "ok": ok_cnt,
            "fail": fail_cnt,
            "timeouts": timeouts,
            "skips": skips,
            "success_pct": succ_pct,
            "first_try_pct": round((ft_cnt / calls) * 100.0, 1) if calls else 0.0,
            "avg_ms": int(sum(lats) / len(lats)) if lats else 0,
            "p50_ms": _percentile(lats, 50),
            "p95_ms": _percentile(lats, 95),
            "wasted_ms": w_ms,
            "retries": sum(max(0, int(x["attempts_count"] or 1) - 1) for x in items),
            "health": health,
        })
    backends.sort(key=lambda r: (r["calls"], r["fail"]), reverse=True)

    insights: list[dict[str, Any]] = []
    tuning: list[dict[str, Any]] = []
    fs_cfg = (cfg.get("modules") or {}).get("fswarm") or {}
    cur_chain = list(((fs_cfg.get("readonly_audit_chains") or {}).get("default")) or ["omniroute", "agx", "hermes", "local_flash"])
    cur_timeouts = dict(fs_cfg.get("backend_timeouts_s") or {})
    healthy_ext = [b["backend"] for b in backends if b["backend"] in _EXTERNAL_BACKENDS and b["health"] == "healthy" and b["calls"] >= 2]
    failing_set = {b["backend"] for b in backends if b["backend"] in _EXTERNAL_BACKENDS and b["calls"] >= 3 and b["success_pct"] <= 20.0}
    for b in backends:
        be = b["backend"]
        if be in _EXTERNAL_BACKENDS and b["calls"] >= 3 and b["success_pct"] <= 20.0:
            insights.append({
                "severity": "high",
                "code": f"backend_failing_{be}",
                "title": f"{be} fails {100 - b['success_pct']:.0f}% of calls",
                "detail": f"{b['fail']}/{b['calls']} failed ({b['timeouts']} timeouts, {b['wasted_ms']}ms wasted).",
                "metric": f"{b['success_pct']}% ok",
            })
            # Only demote `be` when a non-failing backend sits behind it in the chain.
            if healthy_ext and be in cur_chain:
                be_idx = cur_chain.index(be)
                non_fail_after = [x for x in cur_chain[be_idx + 1:] if x != "local_flash" and x not in failing_set]
                if non_fail_after:
                    reordered = [x for x in cur_chain if x != be and x != "local_flash"] + [be]
                    if "local_flash" in cur_chain:
                        reordered.append("local_flash")
                    if reordered != cur_chain:
                        tuning.append({
                            "id": f"demote_{be}",
                            "title": f"Move {be} to end of readonly audit chain",
                            "reason": f"{be} had only {b['success_pct']}% success across {b['calls']} calls.",
                            "config_key": "modules.fswarm.readonly_audit_chains.default",
                            "current_value": cur_chain,
                            "suggested_value": reordered,
                            "safe_auto": True,
                        })
        if be in _EXTERNAL_BACKENDS and b["timeouts"] >= 2 and b["timeouts"] / max(1, b["calls"]) >= 0.4:
            cur_to = int(cur_timeouts.get(be, 40))
            if cur_to > 20:
                new_to = max(15, cur_to // 2)
                tuning.append({
                    "id": f"timeout_{be}",
                    "title": f"Tighten {be} timeout {cur_to}s -> {new_to}s",
                    "reason": f"{b['timeouts']}/{b['calls']} calls timed out; faster fallback saves wait time.",
                    "config_key": f"modules.fswarm.backend_timeouts_s.{be}",
                    "current_value": cur_to,
                    "suggested_value": new_to,
                    "safe_auto": True,
                })
    if wasted_pct >= 25.0 and total_elapsed > 0:
        insights.append({
            "severity": "medium",
            "code": "high_wasted_time",
            "title": f"{wasted_pct:.0f}% of execution time wasted on retries/failures",
            "detail": f"{total_wasted}ms wasted out of {total_elapsed}ms total elapsed.",
            "metric": f"{wasted_pct:.1f}%",
        })
    if local_leaks > 0:
        insights.append({
            "severity": "medium",
            "code": "local_fallback_leaks",
            "title": f"{local_leaks} task(s) leaked back to local host",
            "detail": "External backends failed or were skipped, forcing local AGY quota usage.",
            "metric": f"{local_leaks} leak(s)",
        })
    opt_src = (savings.get("by_source") or {}).get("optimizer") or {}
    if int(opt_src.get("total_elapsed_ms") or 0) >= 60_000 and int(opt_src.get("saved_tokens") or 0) <= 0:
        insights.append({
            "severity": "medium",
            "code": "optimizer_negative_roi",
            "title": "Prompt Optimizer burned latency with zero net savings",
            "detail": f"{int(opt_src.get('total_elapsed_ms', 0) / 1000)}s elapsed across {opt_src.get('events', 0)} calls ({opt_src.get('rejected_no_gain', 0)} rejected).",
            "metric": f"{opt_src.get('avg_ms', 0)}ms avg",
        })
    if not insights and dispatch:
        insights.append({
            "severity": "info",
            "code": "healthy_run",
            "title": "Routing is operating efficiently",
            "detail": f"{first_try_pct:.1f}% first-try success and {offload_pct:.1f}% host offload.",
            "metric": f"Score {score}",
        })

    return {
        "score": score,
        "grade": _grade(score),
        "components": {
            "first_attempt_success_pct": first_try_pct,
            "offload_pct": offload_pct,
            "time_efficiency_pct": time_eff_pct,
            "low_leak_pct": low_leak_pct,
        },
        "summary": {
            "total_events": total_events,
            "dispatch_events": len(dispatch),
            "unmeasured_error_events": unmeasured_err_cnt,
            "total_elapsed_ms": total_elapsed,
            "total_wasted_ms": total_wasted,
            "wasted_time_pct": wasted_pct,
            "retry_count": retries,
            "local_fallback_leaks": local_leaks,
        },
        "backends": backends,
        "insights": insights,
        "tuning_suggestions": tuning,
    }


def compute_stats(
    *,
    time_range: str = "24h",
    view: str = "all",
    backend: str = "",
    category: str = "",
    status: str = "",
    problem_type: str = "",
    repo: str = "",
    mode: str = "",
    include_external: bool | None = None,
) -> dict[str, Any]:
    """Compute unified savings, errors, efficiency score & tuning stats."""
    backfill_from_legacy()
    rng = normalize_range(time_range)
    since_ts = range_to_since_ts(rng)
    cfg = load_config(include_env=False)
    tcfg = (cfg.get("modules") or {}).get("telemetry") or {}
    inc_ext = bool(tcfg.get("include_external_sources", True)) if include_external is None else bool(include_external)
    in_rate = float(tcfg.get("usd_per_1m_input", 2.0))
    out_rate = float(tcfg.get("usd_per_1m_output", 12.0))

    events = query_events(
        since_ts=since_ts, category=category, backend=backend,
        status=status, problem_type=problem_type, repo=repo, mode=mode,
    )
    scoped_filter = bool(backend or category or status or problem_type or repo or mode)
    savings = _compute_savings(events, rng, since_ts, include_external=inc_ext, in_rate=in_rate, out_rate=out_rate)
    if scoped_filter and inc_ext:
        keys = ("fswarm", "optimizer", "relay_offload", "vector_memory", "autopilot")
        savings["totals"]["total_saved_tokens"] = sum(int(savings["by_source"][k]["saved_tokens"]) for k in keys)
        savings["totals"]["total_saved_usd"] = round(sum(float(savings["by_source"][k]["saved_usd"]) for k in keys), 4)
        savings["totals"]["external_excluded_due_to_filter"] = True
    errors = _compute_errors(events)
    efficiency = _compute_efficiency(events, savings, cfg)
    autopilot = compute_autopilot_stats(events)
    if autopilot["actions"]["rollbacks"] > 0 or autopilot["waves"]["failed"] >= 2:
        efficiency["insights"].append({"severity": "high", "code": "autopilot_wave_failures", "title": f"Autopilot had {autopilot['waves']['failed']} failed wave(s) and {autopilot['actions']['rollbacks']} rollback(s)", "detail": f"Wasted {autopilot['timing']['wasted_pct']:.1f}% of wave time.", "metric": f"{autopilot['waves']['success_pct']:.1f}% ok"})
    elif autopilot["sanity"]["rejected"] > max(2, autopilot["sanity"]["approved"] * 2):
        efficiency["insights"].append({"severity": "medium", "code": "autopilot_high_reject_rate", "title": f"Autopilot sanity gate rejected {autopilot['sanity']['rejected']} candidate(s)", "detail": "Consider narrowing focus_areas or adjusting sanity_min_score.", "metric": f"{autopilot['sanity']['rejected']} rej"})
    pg_enabled = bool(tcfg.get("pg_sync", True))
    try:
        from telemetry_store import fetch_unsynced_events
        from vector_client import load_config as _load_vec_cfg

        pg_configured = bool(_load_vec_cfg().is_db_configured)
        unsynced = len(fetch_unsynced_events(limit=500))
    except Exception:
        pg_configured = False
        unsynced = 0
    pg_status = (
        "disabled" if not pg_enabled
        else ("not_configured" if not pg_configured else ("synced" if unsynced == 0 else "pending"))
    )
    if pg_status == "not_configured":
        efficiency["insights"].append({
            "severity": "info",
            "code": "pg_sync_not_configured",
            "title": "PG telemetry sync enabled but DB not configured",
            "detail": f"{unsynced} event(s) remain local in SQLite.",
            "metric": "pg_not_configured",
        })
    return {
        "ok": True,
        "view": view or "all",
        "filters": {
            "range": rng,
            "backend": backend,
            "category": category,
            "status": status,
            "problem_type": problem_type,
            "repo": repo,
            "mode": mode,
            "include_external": inc_ext,
        },
        "pg_sync": {"enabled": pg_enabled, "configured": pg_configured, "unsynced_count": unsynced, "status": pg_status},
        "available_filters": list_distinct_filters(),
        "savings": savings,
        "errors": errors,
        "efficiency": efficiency,
        "autopilot": autopilot,
    }


def apply_tuning_suggestion(suggestion_id: str, *, time_range: str = "7d") -> dict[str, Any]:
    """Validate and apply a safe tuning recommendation directly to config.json."""
    st = compute_stats(time_range=time_range, include_external=False)
    match = next((s for s in st["efficiency"]["tuning_suggestions"] if s["id"] == suggestion_id), None)
    if not match:
        return {"ok": False, "error": f"Tuning suggestion '{suggestion_id}' not found or no longer applicable."}
    if not match.get("safe_auto"):
        return {"ok": False, "error": f"Suggestion '{suggestion_id}' requires manual review."}
    cfg = load_config(include_env=False)
    set_dotted_value(cfg, str(match["config_key"]), match["suggested_value"])
    save_config(cfg)
    return {"ok": True, "applied": match}


def get_statusline_snippet() -> str:
    """Fast (<10ms, SQLite-only) 24h statusline fragment: `eff:84% | save:128k`."""
    try:
        since_ts = range_to_since_ts("24h")
        events = query_events(since_ts=since_ts, limit=500)
        if not events:
            return ""
        cfg = load_config(include_env=False)
        savings = _compute_savings(events, "24h", since_ts, include_external=False, in_rate=2.0, out_rate=12.0)
        eff = _compute_efficiency(events, savings, cfg)
        tok = int(savings["totals"]["total_saved_tokens"])
        return f"eff:{eff['score']}% | save:{_fmt_tok(tok)}"
    except Exception:
        return ""

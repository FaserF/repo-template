"""Unified telemetry recording & statistics aggregation for /autopilot and /quota-burn."""

from __future__ import annotations

import json
import logging
import re
import subprocess
from collections import Counter, defaultdict
from pathlib import Path
from typing import Any

from telemetry_store import (
    _estimate_usd,
    _extract_usage,
    _make_key,
    classify_problem,
    record_event,
)

logger = logging.getLogger("faserf_agy_suite.autopilot_telemetry")

_EXTERNAL_EXEC_BACKENDS = ("fswarm:zero_host_dag", "fswarm:hybrid_native_swarm", "omniroute", "agx", "hermes", "paseo")
_NATIVE_WAVE_OVERHEAD_TOKENS = 1800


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


def _parse_meta(ev: dict[str, Any]) -> dict[str, Any]:
    raw = ev.get("meta_json")
    if isinstance(raw, dict):
        return raw
    try:
        parsed = json.loads(str(raw or "{}"))
        return parsed if isinstance(parsed, dict) else {}
    except (ValueError, TypeError):
        return {}


def _safe_float(val: Any, default: float = 0.0) -> float:
    try:
        return float(val)
    except (TypeError, ValueError):
        return default


def extract_wave_tokens(result: dict[str, Any], cand: dict[str, Any] | None = None, *, execution_backend: str = "") -> tuple[int, int, int, bool]:
    """Return (input_tokens, output_tokens, saved_tokens, is_estimated) for a wave."""
    in_tok, out_tok, exact = _extract_usage(result)
    if not exact:
        exp_in = int(result.get("input_tokens") or 0)
        exp_out = int(result.get("output_tokens") or 0)
        if exp_in > 0 or exp_out > 0:
            in_tok, out_tok, exact = max(0, exp_in), max(0, exp_out), True
        else:
            cand_d = cand or {}
            text_len = (
                len(str(cand_d.get("title") or ""))
                + len(str(cand_d.get("description") or ""))
                + len(str(result.get("summary") or ""))
                + len(str(result.get("lesson") or ""))
                + len(str(result.get("design_spec_md") or ""))
            )
            touched = len(result.get("touched_files") or [])
            in_tok = max(1, (text_len // 4) + (touched * 250))
            out_tok = max(0, (len(str(result.get("summary") or "")) + len(str(result.get("design_spec_md") or ""))) // 4)
    if "saved_tokens" in result and result.get("saved_tokens") is not None:
        saved_tok = max(0, int(result.get("saved_tokens") or 0))
    elif any(b in str(execution_backend or "") for b in _EXTERNAL_EXEC_BACKENDS):
        saved_tok = in_tok + out_tok + _NATIVE_WAVE_OVERHEAD_TOKENS
    else:
        saved_tok = 0
    return in_tok, out_tok, saved_tok, not exact


def record_autopilot_event(
    action: str,
    *,
    session: dict[str, Any] | None = None,
    status: str = "ok",
    ok: bool = True,
    problem_type: str = "",
    backend: str = "",
    domain: str = "",
    wave_number: int | None = None,
    elapsed_ms: int = 0,
    wasted_ms: int = 0,
    input_tokens: int = 0,
    output_tokens: int = 0,
    saved_tokens: int = 0,
    is_estimated: bool = True,
    error_msg: str = "",
    meta: dict[str, Any] | None = None,
    event_key: str | None = None,
    ts: int | None = None,
) -> bool:
    """Persist a single redacted category='autopilot' telemetry event."""
    sess = session or {}
    sid = str(sess.get("session_id") or "")
    repo = str(sess.get("repo_name") or sess.get("repo_root") or "")
    mode = str(sess.get("mode") or "")
    tid = f"{sid}:w{wave_number}" if (sid and wave_number is not None) else (sid or action)
    ev_meta = dict(meta or {})
    if domain and "domain" not in ev_meta:
        ev_meta["domain"] = str(domain)[:32]
    if wave_number is not None and "wave" not in ev_meta:
        ev_meta["wave"] = int(wave_number)
    prob = str(problem_type or "").strip()
    if not prob and not ok:
        prob = classify_problem(error_msg, status=status)
    saved_usd = _estimate_usd(saved_tokens, 0) if saved_tokens > 0 else 0.0
    ek = event_key or (
        _make_key("autopilot", action, sid, wave_number if wave_number is not None else "", status, backend, ts or "")
        if ts is not None
        else None
    )
    try:
        return record_event(
            category="autopilot",
            action=action,
            backend=backend or "autopilot",
            status=status,
            problem_type=prob,
            mode=mode,
            repo=repo,
            task_id=tid,
            ok=ok,
            attempts_count=1,
            first_try_ok=ok,
            elapsed_ms=max(0, int(elapsed_ms)),
            wasted_ms=max(0, int(wasted_ms)),
            input_tokens=max(0, int(input_tokens)),
            output_tokens=max(0, int(output_tokens)),
            saved_tokens=max(0, int(saved_tokens)),
            saved_usd=saved_usd,
            is_estimated=is_estimated,
            error_msg=error_msg,
            meta=ev_meta,
            ts=ts,
            event_key=ek,
        )
    except Exception as exc:  # noqa: BLE001
        logger.debug("Autopilot telemetry skipped: %s", exc)
        return False


def accumulate_session_stats(
    session: dict[str, Any],
    *,
    outcome: str = "",
    elapsed_ms: int = 0,
    wasted_ms: int = 0,
    input_tokens: int = 0,
    output_tokens: int = 0,
    saved_tokens: int = 0,
    actions: dict[str, Any] | None = None,
    sanity_rejected_delta: int = 0,
    quota_delta_pct: float = 0.0,
) -> dict[str, Any]:
    """Update rolling in-session stats counters on `session['stats']`."""
    st = session.setdefault("stats", {})
    st["sanity_rejected"] = int(st.get("sanity_rejected") or 0) + max(0, int(sanity_rejected_delta))
    st["total_elapsed_ms"] = int(st.get("total_elapsed_ms") or 0) + max(0, int(elapsed_ms))
    st["total_wasted_ms"] = int(st.get("total_wasted_ms") or 0) + max(0, int(wasted_ms))
    st["input_tokens"] = int(st.get("input_tokens") or 0) + max(0, int(input_tokens))
    st["output_tokens"] = int(st.get("output_tokens") or 0) + max(0, int(output_tokens))
    st["saved_tokens"] = int(st.get("saved_tokens") or 0) + max(0, int(saved_tokens))
    if quota_delta_pct > 0:
        st["quota_burned_pct"] = round(float(st.get("quota_burned_pct") or 0.0) + float(quota_delta_pct), 2)
    act = actions or {}
    if outcome == "skipped":
        st["waves_skipped"] = int(st.get("waves_skipped") or 0) + 1
    if isinstance(act.get("rollback"), dict):
        st["rollbacks"] = int(st.get("rollbacks") or 0) + 1
    if isinstance(act.get("automerge"), dict) and act["automerge"].get("merged"):
        st["automerged"] = int(st.get("automerged") or 0) + 1
    if isinstance(act.get("proposal"), dict) and act["proposal"].get("ok"):
        st["proposals"] = int(st.get("proposals") or 0) + 1
    if isinstance(act.get("dev_deploy"), dict) and not act["dev_deploy"].get("skipped"):
        key = "dev_deploy_ok" if act["dev_deploy"].get("ok") else "dev_deploy_fail"
        st[key] = int(st.get(key) or 0) + 1
    return st


def compact_quota_summary(quota: dict[str, Any] | None) -> dict[str, Any]:
    """Strip bulky per-account email arrays when storing or returning quota envelopes."""
    q = quota if isinstance(quota, dict) else {}
    keep = (
        "remaining_pct", "band", "recommended_action", "fswarm_mode",
        "max_files_per_wave", "ready_accounts_count", "active_account",
        "source", "self_node", "quota_exhausted", "paid_credit_burn_allowed",
    )
    out = {k: q[k] for k in keep if k in q}
    if "ready_accounts_count" not in out and isinstance(q.get("ready_accounts"), list):
        out["ready_accounts_count"] = len(q["ready_accounts"])
    return out


def compact_session_view(session: dict[str, Any] | None) -> dict[str, Any]:
    """Return a spill-free summary of an autopilot session (use verbose=True for full dict)."""
    s = session if isinstance(session, dict) else {}
    keep = (
        "session_id", "repo_name", "repo_root", "conversation_id", "status", "mode",
        "domains", "focus_areas", "active_wave", "waves_completed", "waves_failed",
        "consecutive_no_progress", "grill_me_required", "grill_me_completed",
        "stop_reason", "started_at", "resumed_at", "updated_at", "stopped_at",
        "target_duration_minutes", "min_duration_minutes", "stats",
    )
    out = {k: s[k] for k in keep if k in s}
    if "last_quota" in s:
        out["last_quota"] = compact_quota_summary(s.get("last_quota"))
    hist = s.get("history") if isinstance(s.get("history"), list) else []
    out["history"] = hist[-5:]
    out["history_total"] = len(hist)
    seen = s.get("seen_titles") if isinstance(s.get("seen_titles"), list) else []
    out["seen_titles_count"] = len(seen)
    return out


def summarize_session_stats(session: dict[str, Any] | None) -> dict[str, Any]:
    """Return a compact stats snapshot directly from session state."""
    sess = session or {}
    st = sess.get("stats") or {}
    ok_w = int(sess.get("waves_completed") or 0)
    fail_w = int(sess.get("waves_failed") or 0)
    skip_w = int(st.get("waves_skipped") or 0)
    tot_w = ok_w + fail_w + skip_w
    elapsed = int(st.get("total_elapsed_ms") or 0)
    wasted = int(st.get("total_wasted_ms") or 0)
    return {
        "waves_total": tot_w,
        "waves_completed": ok_w,
        "waves_failed": fail_w,
        "waves_skipped": skip_w,
        "success_pct": round((ok_w / tot_w) * 100.0, 1) if tot_w else 0.0,
        "sanity_rejected": int(st.get("sanity_rejected") or 0),
        "rollbacks": int(st.get("rollbacks") or 0),
        "automerged": int(st.get("automerged") or 0),
        "proposals": int(st.get("proposals") or 0),
        "dev_deploy_ok": int(st.get("dev_deploy_ok") or 0),
        "dev_deploy_fail": int(st.get("dev_deploy_fail") or 0),
        "total_elapsed_ms": elapsed,
        "total_wasted_ms": wasted,
        "wasted_pct": round((wasted / elapsed) * 100.0, 1) if elapsed > 0 else 0.0,
        "input_tokens": int(st.get("input_tokens") or 0),
        "output_tokens": int(st.get("output_tokens") or 0),
        "saved_tokens": int(st.get("saved_tokens") or 0),
        "quota_burned_pct": round(float(st.get("quota_burned_pct") or 0.0), 2),
    }


def compute_autopilot_stats(events: list[dict[str, Any]]) -> dict[str, Any]:
    """Aggregate unified statistics for category='autopilot' events."""
    ap = [e for e in events if str(e.get("category") or "") == "autopilot"]
    sess_started = 0
    sess_stopped = 0
    stop_reasons: Counter[str] = Counter()
    waves_ok = waves_fail = waves_skip = 0
    by_domain: Counter[str] = Counter()
    by_delivery: Counter[str] = Counter()
    by_backend: dict[str, dict[str, int]] = defaultdict(lambda: {"total": 0, "ok": 0, "fail": 0})
    sanity_scores: list[float] = []
    sanity_ok = sanity_rej = 0
    by_critic: Counter[str] = Counter()
    dep_ok = dep_fail = automerged = proposals = rollbacks = rotations = compactions = 0
    in_tok = out_tok = saved_tok = est_cnt = exact_cnt = 0
    saved_usd = 0.0
    total_elapsed = total_wasted = 0
    wave_lats: list[int] = []
    quota_burns: list[float] = []
    prob_types: Counter[str] = Counter()

    for ev in ap:
        act = str(ev.get("action") or "")
        ok = bool(ev.get("ok"))
        st = str(ev.get("status") or "")
        meta = _parse_meta(ev)
        in_tok += int(ev.get("input_tokens") or 0)
        out_tok += int(ev.get("output_tokens") or 0)
        saved_tok += int(ev.get("saved_tokens") or 0)
        saved_usd += float(ev.get("saved_usd") or 0.0)
        if ev.get("is_estimated", True):
            est_cnt += 1
        else:
            exact_cnt += 1
        if not ok or st in ("failed", "timeout", "rollback"):
            prob_types[str(ev.get("problem_type") or st or "error")] += 1

        if act == "session_start":
            sess_started += 1
        elif act == "session_stop":
            sess_stopped += 1
            if meta.get("stop_reason"):
                stop_reasons[str(meta["stop_reason"])] += 1
            qburn = _safe_float(meta.get("quota_burned_pct"), 0.0)
            if qburn > 0:
                quota_burns.append(qburn)
        elif act == "sanity_check":
            by_critic[str(ev.get("backend") or "heuristic")] += 1
            if "sanity_score" in meta:
                sanity_scores.append(_safe_float(meta["sanity_score"], 0.0))
            if ok and st != "rejected":
                sanity_ok += 1
            else:
                sanity_rej += 1
        elif act == "wave_complete":
            em = int(ev.get("elapsed_ms") or 0)
            wm = int(ev.get("wasted_ms") or 0)
            total_elapsed += em
            total_wasted += wm
            if em > 0:
                wave_lats.append(em)
            if st == "skipped":
                waves_skip += 1
            elif ok:
                waves_ok += 1
            else:
                waves_fail += 1
            dom = str(meta.get("domain") or "unknown")
            by_domain[dom] += 1
            dm = str(meta.get("delivery_mode") or "unknown")
            by_delivery[dm] += 1
            be = str(ev.get("backend") or "autopilot")
            by_backend[be]["total"] += 1
            by_backend[be]["ok" if ok else "fail"] += 1
        elif act == "dev_deploy":
            if ok:
                dep_ok += 1
            else:
                dep_fail += 1
        elif act == "automerge" and meta.get("merged"):
            automerged += 1
        elif act == "proposal" and ok:
            proposals += 1
        elif act == "rollback":
            rollbacks += 1
        elif act == "account_rotation":
            rotations += 1
        elif act == "compact":
            compactions += 1

    waves_tot = waves_ok + waves_fail + waves_skip
    succ_pct = round((waves_ok / waves_tot) * 100.0, 1) if waves_tot else 0.0
    wasted_pct = round((total_wasted / total_elapsed) * 100.0, 1) if total_elapsed > 0 else 0.0
    san_tot = sanity_ok + sanity_rej
    san_pct = round((sanity_ok / san_tot) * 100.0, 1) if san_tot else 100.0
    time_eff = max(0.0, 100.0 - wasted_pct)
    has_waves = waves_tot > 0
    score = max(0, min(100, round(0.50 * succ_pct + 0.30 * time_eff + 0.20 * san_pct))) if has_waves else 0
    return {
        "total_events": len(ap),
        "efficiency_score": score,
        "grade": _grade(score) if has_waves else "N/A",
        "sessions": {"started": sess_started, "stopped": sess_stopped, "stop_reasons": dict(stop_reasons)},
        "waves": {
            "total": waves_tot,
            "completed": waves_ok,
            "failed": waves_fail,
            "skipped": waves_skip,
            "success_pct": succ_pct,
            "by_domain": dict(by_domain),
            "by_delivery_mode": dict(by_delivery),
            "by_backend": {k: dict(v) for k, v in by_backend.items()},
        },
        "sanity": {
            "checked": san_tot,
            "approved": sanity_ok,
            "rejected": sanity_rej,
            "avg_score": round(sum(sanity_scores) / len(sanity_scores), 2) if sanity_scores else 0.0,
            "by_critic_backend": dict(by_critic),
        },
        "actions": {
            "dev_deploy_ok": dep_ok,
            "dev_deploy_fail": dep_fail,
            "automerged": automerged,
            "proposals_created": proposals,
            "rollbacks": rollbacks,
            "rotations": rotations,
            "compactions": compactions,
        },
        "tokens": {
            "input_tokens": in_tok,
            "output_tokens": out_tok,
            "saved_tokens": saved_tok,
            "saved_usd": round(saved_usd, 4),
            "estimated_count": est_cnt,
            "exact_count": exact_cnt,
        },
        "timing": {
            "total_elapsed_ms": total_elapsed,
            "total_wasted_ms": total_wasted,
            "wasted_pct": wasted_pct,
            "avg_wave_ms": int(sum(wave_lats) / len(wave_lats)) if wave_lats else 0,
        },
        "quota": {
            "total_burn_pct": round(sum(quota_burns), 2),
            "avg_burn_pct": round(sum(quota_burns) / len(quota_burns), 2) if quota_burns else 0.0,
        },
        "problems": {"total": sum(prob_types.values()), "by_type": [{"problem_type": k, "count": v} for k, v in prob_types.most_common()]},
    }


def reconcile_unrecorded_git_waves(repo_root: Any, session: dict[str, Any], now_ts: int) -> dict[str, Any]:
    """Reconcile unrecorded non-skip-ci git commits made during the session window when waves_completed == 0."""
    root = Path(repo_root)
    if int(session.get("waves_completed") or 0) > 0 or int(session.get("waves_failed") or 0) > 0:
        return {"reconciled": False, "reason": "waves_already_recorded"}
    if not (root / ".git").exists():
        return {"reconciled": False, "reason": "not_git_repo"}
    started_at = int(session.get("started_at") or 0)
    if started_at <= 0:
        return {"reconciled": False, "reason": "missing_started_at"}
    try:
        res = subprocess.run(
            ["git", "log", f"--since={started_at}", f"--until={now_ts + 60}", "--format=%H\x1f%s", "--no-merges", "-n", "20"],
            cwd=str(root),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=5,
            check=False,
        )
    except (OSError, subprocess.SubprocessError):
        return {"reconciled": False, "reason": "git_log_failed"}
    if res.returncode != 0 or not res.stdout.strip():
        return {"reconciled": False, "reason": "no_commits_in_window"}
    commits: list[tuple[str, str]] = []
    pr_nums: list[int] = []
    for line in res.stdout.splitlines():
        if "\x1f" not in line:
            continue
        sha, subj = line.split("\x1f", 1)
        if "[skip ci]" in subj.lower():
            continue
        commits.append((sha.strip()[:12], subj.strip()))
        for m in re.findall(r"\(#(\d+)\)", subj):
            num = int(m)
            if num not in pr_nums:
                pr_nums.append(num)
    if not commits:
        return {"reconciled": False, "reason": "only_skip_ci_commits"}
    count = min(len(commits), 20)
    est_saved = count * 1500
    session["waves_completed"] = count
    hist = session.setdefault("history", [])
    for idx, (sha, subj) in enumerate(commits[:count], start=1):
        hist.append({"wave": idx, "title": f"{subj} ({sha})", "domain": "optimizations", "delivery_mode": "reconciled", "outcome": "completed", "elapsed_ms": 0, "ts": now_ts, "reconciled": True})
    accumulate_session_stats(session, outcome="completed", elapsed_ms=0, wasted_ms=0, input_tokens=0, output_tokens=0, saved_tokens=est_saved, actions={})
    record_autopilot_event(
        "wave_complete",
        session=session,
        status="ok",
        ok=True,
        backend="git_reconcile",
        domain="optimizations",
        saved_tokens=est_saved,
        is_estimated=True,
        meta={"reconciled_commits": count, "pr_numbers": pr_nums},
    )
    return {"reconciled": True, "commits": count, "pr_numbers": pr_nums}

"""State machine and orchestration engine for /autopilot and /quota-burn."""

from __future__ import annotations

import json
import logging
import os
import time
import urllib.error
import urllib.request
import uuid
from pathlib import Path
from typing import Any

import autopilot_state as _state
from autopilot_config import (
    compute_duration_window,
    compute_tolerance_minutes,
    merged_autopilot_config,
    parse_autopilot_args,
)
from autopilot_discovery import discover_candidates
from autopilot_git_ci import (
    rollback_wave_files,
    run_safe_dev_deploy,
    try_automerge_green_pr,
)
from autopilot_memory import recall_repo_context, record_wave_learning
from autopilot_quota import (
    _read_fleet_quota_cache,
    evaluate_quota_envelope,
    try_fleet_account_rotation,
)
from autopilot_sanity import evaluate_candidate_sanity
from autopilot_secrets import bootstrap_infisical_secrets
from autopilot_state import AUTOPILOT_DIR, HANDOFF_DIR, HANDOFF_FILE, SESSION_FILE
from autopilot_telemetry import (
    accumulate_session_stats,
    compact_quota_summary,
    compact_session_view,
    extract_wave_tokens,
    reconcile_unrecorded_git_waves,
    record_autopilot_event,
    summarize_session_stats,
)
from config_store import load_config
from workspace_state import resolve_repo_root

logger = logging.getLogger("faserf_agy_suite.autopilot_engine")
_EARLY_STOP_EXEMPT_REASONS = frozenset({
    "user_stopped", "duration_complete", "quota_burn_floor_reached",
    "quota_exhausted", "stagnation_circuit_breaker",
})
__all__ = ["AUTOPILOT_DIR", "HANDOFF_DIR", "HANDOFF_FILE", "SESSION_FILE", "_save_session", "_session_path", "load_autopilot_session", "write_quotanap_handoff"]


def _session_path(cwd: str | Path) -> Path:
    return _state._session_path(resolve_repo_root(cwd), resolved=True)


def load_autopilot_session(cwd: str | Path = ".", *, conversation_id: str = "") -> dict[str, Any] | None:
    return _state.load_autopilot_session(resolve_repo_root(cwd), conversation_id=conversation_id, resolved=True)


def _save_session(cwd: str | Path, session: dict[str, Any]) -> Path:
    return _state.save_autopilot_session(resolve_repo_root(cwd), session, resolved=True)


def write_quotanap_handoff(cwd: str | Path, session: dict[str, Any], *, completed: bool, next_action: str = "") -> Path:
    return _state.write_quotanap_handoff(resolve_repo_root(cwd), session, completed=completed, next_action=next_action, resolved=True)


def _notify_telegram(title: str, body_html: str, *, allow: bool = True) -> dict[str, Any]:
    if not allow:
        return {"ok": False, "skipped": True}
    try:
        from aegisbot_bridge import send_card

        return send_card(title, body_html, tag="autopilot")
    except (OSError, ValueError, RuntimeError) as exc:
        logger.debug("Telegram notification skipped: %s", exc)
        return {"ok": False, "error": str(exc)[:120]}


def _resolve_repo_full_name(repo_root: Path) -> str:
    """Resolve `owner/repo` from git origin remote, falling back to `FaserF/<name>`."""
    try:
        import re
        import subprocess

        res = subprocess.run(
            ["git", "remote", "get-url", "origin"],
            cwd=str(repo_root),
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=5,
            check=False,
        )
        if res.returncode == 0 and res.stdout.strip():
            raw = res.stdout.strip().removesuffix(".git")
            m = re.search(r"github\.com[:/]([^/\s]+/[^/\s]+)$", raw, re.I)
            if m:
                return m.group(1)
    except (OSError, subprocess.SubprocessError) as exc:
        logger.debug("origin remote lookup skipped: %s", exc)
    return f"FaserF/{repo_root.name}"


def _sync_scrum_proposal(repo_root: Path, session_id: str, candidate: dict[str, Any], sanity: dict[str, Any], design_spec_md: str) -> dict[str, Any]:
    try:
        from scrum_bridge import scrum_create

        return scrum_create({
            "title": str(candidate.get("title") or "Autopilot Feature Proposal")[:180],
            "prompt": str(candidate.get("description") or candidate.get("title") or ""),
            "repo_full_name": _resolve_repo_full_name(repo_root),
            "repo_path": str(repo_root),
            "kind": "proposal",
            "status": "planned",
            "priority": "P2",
            "labels": ["proposal", "status:ai-ready"],
            "complexity_tier": "complex_epic",
            "sanity_score": float(sanity.get("sanity_score") or 0.75),
            "design_spec_md": design_spec_md,
            "autopilot_session_id": session_id,
            "dedup_key": f"ap-prop:{repo_root.name}:{str(candidate.get('title') or '')[:60]}",
            "source": "autopilot",
        })
    except Exception as exc:  # noqa: BLE001
        logger.debug("Scrum proposal sync skipped: %s", exc)
        return {"ok": False, "error": str(exc)[:160]}


_BOOTSTRAP_SOURCE_LABELS: dict[str, str] = {
    "env": "env",
    "mcphub_infisical": "mcphub_infisical",
    "infisical_skipped": "infisical_skipped",
    "mcphub_error": "mcphub_error",
}


def _summarize_env_bootstrap(raw: dict[str, Any]) -> dict[str, Any]:
    """Return a taint-free summary of runtime env bootstrap with no secret names/values."""
    return {
        "ok": True if raw.get("ok") else False,
        "source": _BOOTSTRAP_SOURCE_LABELS.get(str(raw.get("source") or "").strip(), "n/a"),
        "resolved_count": sum(1 for _ in (raw.get("resolved_keys") or ())),
        "missing_count": sum(1 for _ in (raw.get("missing_keys") or ())),
    }


def start_autopilot(cwd: str | Path, raw_args: str = "", *, conversation_id: str = "", dry_run: bool = False) -> dict[str, Any]:
    root = resolve_repo_root(cwd)
    ap_cfg = merged_autopilot_config(load_config())
    spec = parse_autopilot_args(raw_args, default_cfg=ap_cfg)
    if dry_run:
        spec["dry_run"] = True
    if spec["action"] == "status":
        return get_autopilot_status(root, conversation_id=conversation_id)
    if spec["action"] == "stop":
        return stop_autopilot(root, reason="user_stopped", conversation_id=conversation_id)
    if spec["action"] == "resume":
        existing = load_autopilot_session(root, conversation_id=conversation_id)
        if existing:
            now_r = int(time.time())
            prev_target = int(existing.get("target_duration_minutes") or ap_cfg.get("default_duration_minutes", 120))
            prev_start = int(existing.get("resumed_at") or existing.get("started_at") or now_r)
            prev_end = int(existing.get("stopped_at") or existing.get("updated_at") or now_r)
            prev_elapsed_min = max(0, round((prev_end - prev_start) / 60.0))
            if conversation_id and not str(existing.get("conversation_id") or "").strip():
                existing["conversation_id"] = conversation_id
            existing["status"], existing["stop_reason"] = "active", ""
            existing["consecutive_no_progress"], existing["resumed_at"], existing["last_wave_ts"] = 0, now_r, now_r
            ext_min: int | None = None
            if spec.get("explicit_duration_minutes") is not None:
                ext_min = int(spec["explicit_duration_minutes"])
            elif int(existing.get("deadline_ts") or 0) <= now_r:
                ext_min = max(15, prev_target - prev_elapsed_min) if 0 < prev_elapsed_min < prev_target else prev_target
            if ext_min is not None:
                tol_min = compute_tolerance_minutes(ext_min, int(ap_cfg.get("duration_tolerance_minutes", 20)))
                min_min = max(5, ext_min - tol_min)
                existing.update({
                    "target_duration_minutes": ext_min, "min_duration_minutes": min_min,
                    "duration_tolerance_minutes": tol_min, "adaptive_extend": False,
                    "soft_min_end_ts": now_r + (min_min * 60), "min_end_ts": now_r + (min_min * 60),
                    "deadline_ts": now_r + (ext_min * 60), "hard_deadline_ts": now_r + ((ext_min + tol_min) * 60),
                })
            if spec.get("explicit_domains"):
                merged_dom = list(dict.fromkeys([*(existing.get("domains") or []), *(spec.get("domains") or [])]))
                existing["domains"], existing["explicit_domains"] = merged_dom, True
            existing["grill_me_required"], existing["grill_me_completed"] = False, True
            _save_session(root, existing)
            nw = next_autopilot_wave(root, conversation_id=conversation_id)
            return {
                "ok": True,
                "resumed": True,
                "session": existing,
                "window": compute_duration_window(existing, now_r),
                "env_bootstrap": _summarize_env_bootstrap(existing.get("env_bootstrap") or {}) if existing.get("env_bootstrap") else {"ok": True, "source": "n/a", "resolved_count": 0, "missing_count": 0},
                "quota": nw.get("quota") or existing.get("last_quota") or {},
                "memory_hits": int(existing.get("memory_hits") or 0),
                "next_wave": nw,
            }

    now = int(time.time())
    env_bootstrap = _summarize_env_bootstrap(bootstrap_infisical_secrets(project_slug=str(ap_cfg.get("infisical_project_slug") or "Jarvis-Fleet"), env_slug=str(ap_cfg.get("infisical_env") or "prod")))
    quota_env = evaluate_quota_envelope(mode=spec["mode"], burn_floor_pct=spec["burn_floor_pct"])
    memory_ctx = recall_repo_context(root, spec.get("custom_instructions") or "")
    soft_min_end_ts = now + (int(spec["min_duration_minutes"]) * 60)
    deadline_ts = now + (int(spec["target_duration_minutes"]) * 60)
    hard_deadline_ts = now + ((int(spec["target_duration_minutes"]) + int(spec["duration_tolerance_minutes"])) * 60)
    session: dict[str, Any] = {
        "session_id": f"ap_{uuid.uuid4().hex[:10]}", "repo_root": str(root), "repo_name": root.name,
        "conversation_id": conversation_id, "status": "active", "started_at": now,
        "soft_min_end_ts": soft_min_end_ts, "min_end_ts": soft_min_end_ts,
        "deadline_ts": deadline_ts, "hard_deadline_ts": hard_deadline_ts,
        "raw_prompt": str(raw_args or "").strip(),
        "grill_me_completed": not bool(spec.get("grill_me_required")),
        **spec, "waves_completed": 0, "waves_failed": 0, "consecutive_no_progress": 0,
        "seen_titles": [], "history": [], "env_bootstrap": env_bootstrap,
        "last_quota": compact_quota_summary(quota_env), "initial_quota_pct": quota_env.get("remaining_pct"),
        "prev_quota_pct": quota_env.get("remaining_pct"), "last_wave_ts": now,
        "memory_hits": len(memory_ctx.get("hits") or []),
        "pinned_guardrails": [str(h.get("title") or "") for h in (memory_ctx.get("pinned") or [])[:5]], "stop_reason": "",
    }
    _save_session(root, session)
    write_quotanap_handoff(root, session, completed=False, next_action="Execute wave 1")
    record_autopilot_event(
        "session_start",
        session=session,
        backend="autopilot",
        meta={"quota_pct": quota_env.get("remaining_pct"), "quota_band": quota_env.get("band"), "memory_hits": session["memory_hits"], "focus_areas": list(session.get("focus_areas") or [])[:6]},
    )
    return {"ok": True, "session": session, "env_bootstrap": env_bootstrap, "quota": quota_env, "memory_hits": session["memory_hits"], "next_wave": next_autopilot_wave(root, memory_ctx=memory_ctx, quota_env=quota_env, conversation_id=conversation_id)}


def next_autopilot_wave(cwd: str | Path, *, memory_ctx: dict[str, Any] | None = None, quota_env: dict[str, Any] | None = None, use_external_critic: bool = True, fast_hook: bool = False, conversation_id: str = "") -> dict[str, Any]:
    root = resolve_repo_root(cwd)
    session = load_autopilot_session(root, conversation_id=conversation_id)
    if not session or session.get("status") != "active":
        return {"ok": False, "action": "stop", "reason": "no_active_session"}
    now = int(time.time())
    if int(session.get("consecutive_no_progress") or 0) >= int(session.get("stagnation_limit") or 3):
        stop_autopilot(root, reason="stagnation_circuit_breaker", conversation_id=conversation_id)
        return {"ok": True, "action": "stop", "reason": "stagnation_circuit_breaker"}
    if quota_env is not None:
        qenv = quota_env
    elif fast_hook:
        cached_quota = session.get("last_quota")
        if isinstance(cached_quota, dict) and (now - int(session.get("updated_at") or 0)) < 300:
            qenv = cached_quota
        else:
            qenv = evaluate_quota_envelope(mode=str(session.get("mode") or "full"), burn_floor_pct=float(session.get("burn_floor_pct") or 1.0), fleet_summary={}, fallback_quota=session.get("last_quota"))
    else:
        qenv = evaluate_quota_envelope(mode=str(session.get("mode") or "full"), burn_floor_pct=float(session.get("burn_floor_pct") or 1.0), fallback_quota=session.get("last_quota"))
    session["last_quota"] = compact_quota_summary(qenv)
    if qenv.get("recommended_action") == "drain_complete":
        _save_session(root, session)
        stop_autopilot(root, reason="quota_burn_floor_reached", conversation_id=conversation_id)
        return {"ok": True, "action": "stop", "reason": "quota_burn_floor_reached", "quota": qenv}
    if not fast_hook and qenv.get("recommended_action") == "switch_account_or_zero_host" and qenv.get("ready_accounts"):
        rot = try_fleet_account_rotation(str(qenv.get("self_node") or ""), list(qenv["ready_accounts"]), current_email=str(qenv.get("active_account") or ""))
        session["last_rotation"] = rot
        record_autopilot_event("account_rotation", session=session, status="ok" if rot.get("ok") else "failed", ok=bool(rot.get("ok")), backend="agy_fleet", error_msg="" if rot.get("ok") else str(rot.get("error") or rot.get("reason") or ""))
        if rot.get("ok") and quota_env is None:
            qenv = evaluate_quota_envelope(mode=str(session.get("mode") or "full"), burn_floor_pct=float(session.get("burn_floor_pct") or 1.0))
            session["last_quota"] = compact_quota_summary(qenv)
        _save_session(root, session)
    hard_cap_ts = int(session.get("resumed_at") or session.get("started_at") or now) + (12 * 3600)
    win = compute_duration_window(session, now)
    if (win["phase"] == "expired" and not session.get("adaptive_extend")) or now >= hard_cap_ts:
        _save_session(root, session)
        stop_autopilot(root, reason="duration_complete", force=True, conversation_id=conversation_id)
        return {"ok": True, "action": "stop", "reason": "duration_complete", "quota": qenv, "window": win}
    active_wave = session.get("active_wave")
    if isinstance(active_wave, dict) and active_wave.get("candidate"):
        _save_session(root, session)
        return {"ok": True, "action": "execute_wave", "wave": active_wave, "quota": qenv, "window": win, "resumed_active_wave": True}
    if win["phase"] == "grace" and not session.get("adaptive_extend"):
        _save_session(root, session)
        stop_autopilot(root, reason="duration_complete", force=True, conversation_id=conversation_id)
        return {"ok": True, "action": "stop", "reason": "duration_complete", "quota": qenv, "window": win}

    mem = memory_ctx if memory_ctx is not None else ({"hits": [], "pinned": []} if fast_hook else recall_repo_context(root, str(session.get("custom_instructions") or "")))
    allow_remote = not bool(session.get("dry_run")) and not fast_hook
    candidates = discover_candidates(root, session, qenv, seen_titles=list(session.get("seen_titles") or []), include_ci=allow_remote, include_scrum=allow_remote)
    if not candidates:
        if win["phase"] != "main":
            stop_autopilot(root, reason="no_roi_candidates_remaining", conversation_id=conversation_id)
            return {"ok": True, "action": "stop", "reason": "no_roi_candidates_remaining", "quota": qenv, "window": win}
        return {"ok": True, "action": "idle_wait", "reason": "below_min_duration_no_candidates", "quota": qenv, "window": win}

    chosen, sanity, seen, san_rej = None, None, list(session.get("seen_titles") or []), 0
    for cand in candidates[:6]:
        ev = evaluate_candidate_sanity(cand, root, mem, min_score=float(session.get("sanity_min_score") or 0.70), max_direct_main_files=int(session.get("max_direct_main_files") or 6), use_external_critic=use_external_critic and allow_remote)
        c_ms = int(ev.get("critic_elapsed_ms") or 0)
        record_autopilot_event(
            "sanity_check",
            session=session,
            status="ok" if ev["approved"] else "rejected",
            ok=bool(ev["approved"]),
            problem_type="" if ev["approved"] else "sanity_rejected",
            backend=str(ev.get("critic_backend") or "heuristic"),
            domain=str(cand.get("domain") or ""),
            elapsed_ms=c_ms,
            wasted_ms=0 if ev["approved"] else c_ms,
            meta={"sanity_score": ev.get("sanity_score"), "complexity_tier": ev.get("complexity_tier"), "delivery_mode": ev.get("delivery_mode")},
        )
        if ev["approved"]:
            chosen, sanity = cand, ev
            break
        san_rej += 1
        seen.append(str(cand.get("title") or ""))
    if san_rej:
        accumulate_session_stats(session, sanity_rejected_delta=san_rej)
    session["seen_titles"] = seen[-60:]
    if not chosen or not sanity:
        session["consecutive_no_progress"] = int(session.get("consecutive_no_progress") or 0) + 1
        _save_session(root, session)
        return {"ok": True, "action": "skip", "reason": "all_candidates_rejected_by_sanity_gate", "quota": qenv}

    wave_num = int(session.get("waves_completed") or 0) + int(session.get("waves_failed") or 0) + 1
    backend = "fswarm:zero_host_dag" if qenv.get("fswarm_mode") == "zero_host_dag" else ("subagent" if int(sanity.get("estimated_files") or 1) <= 2 else "fswarm:hybrid_native_swarm")
    wave = {"wave_number": wave_num, "candidate": chosen, "sanity": sanity, "delivery_mode": sanity["delivery_mode"], "execution_backend": backend, "quota_band": qenv["band"], "fswarm_mode": qenv["fswarm_mode"], "max_files": qenv["max_files_per_wave"], "started_at": now}
    session["active_wave"] = wave
    _save_session(root, session)
    return {"ok": True, "action": "execute_wave", "wave": wave, "quota": qenv}


def _refresh_cached_quota_if_newer(session: dict[str, Any]) -> None:
    """Update `last_quota` locally (zero network) when `fleet_quota_cache.json` is newer than session state."""
    cached = _read_fleet_quota_cache()
    if not cached:
        return
    if int(cached.get("ts") or 0) <= int(session.get("updated_at") or 0):
        return
    qenv = evaluate_quota_envelope(
        mode=str(session.get("mode") or "full"),
        burn_floor_pct=float(session.get("burn_floor_pct") or 1.0),
        fleet_summary=cached,
        local_overview={},
        fallback_quota=session.get("last_quota"),
    )
    session["last_quota"] = compact_quota_summary(qenv)


def complete_autopilot_wave(cwd: str | Path, result: dict[str, Any], *, conversation_id: str = "") -> dict[str, Any]:
    root = resolve_repo_root(cwd)
    session = load_autopilot_session(root, conversation_id=conversation_id)
    if not session:
        return {"ok": False, "error": "no_active_session"}
    active = session.get("active_wave") or {}
    cand = active.get("candidate") or result.get("candidate") or {}
    sanity = active.get("sanity") or result.get("sanity") or {}
    outcome = str(result.get("outcome") or "completed").lower()
    domain = str(cand.get("domain") or result.get("domain") or "optimizations")
    delivery_mode = str(active.get("delivery_mode") or result.get("delivery_mode") or "direct_main")
    actions: dict[str, Any] = {}
    if outcome == "failed":
        session["waves_failed"] = int(session.get("waves_failed") or 0) + 1
        session["consecutive_no_progress"] = int(session.get("consecutive_no_progress") or 0) + 1
        if result.get("touched_files") or result.get("untracked_files"):
            actions["rollback"] = rollback_wave_files(root, list(result.get("touched_files") or []), list(result.get("untracked_files") or []))
    elif delivery_mode == "board_proposal_only":
        spec_md = str(result.get("design_spec_md") or f"## Proposal: {cand.get('title')}\n\n{cand.get('description') or ''}")
        actions["proposal"] = _sync_scrum_proposal(root, str(session["session_id"]), cand, sanity, spec_md)
        actions["telegram"] = _notify_telegram(f"Autopilot Proposal · {root.name}", f"<b>{cand.get('title')}</b>\nROI: {sanity.get('sanity_score')} · Tier: complex_epic", allow=bool(session.get("allow_telegram", True)))
        session["waves_completed"], session["consecutive_no_progress"] = int(session.get("waves_completed") or 0) + 1, 0
    else:
        deploy_res = run_safe_dev_deploy(root, mode=str(session.get("dev_deploy_mode") or "safe_auto"), allow_prod=bool(session.get("allow_prod_deploy")))
        actions["dev_deploy"] = deploy_res
        if result.get("pr_number") and delivery_mode == "branch_pr_automerge":
            actions["automerge"] = try_automerge_green_pr(root, int(result["pr_number"]), domain=domain, lens_verdict=str(result.get("lens_verdict") or "PASS"), deploy_ok=bool(deploy_res.get("ok")), auto_merge_non_feature=bool(session.get("auto_merge_non_feature_prs", True)))
        session["waves_completed"], session["consecutive_no_progress"] = int(session.get("waves_completed") or 0) + 1, 0
    title = str(cand.get("title") or result.get("title") or f"Wave {active.get('wave_number', 0)}")
    actions["learning"] = record_wave_learning(root, {"session_id": session.get("session_id"), "title": title, "domain": domain, "outcome": outcome, "lesson": str(result.get("lesson") or result.get("summary") or ""), "issue_key": str(result.get("issue_key") or cand.get("issue_key") or ""), "files": list(result.get("touched_files") or [])}, pinned=bool(result.get("pinned", False)))
    now_ts = int(time.time())
    _refresh_cached_quota_if_newer(session)
    wave_num = active.get("wave_number") or (int(session.get("waves_completed") or 0) + int(session.get("waves_failed") or 0))
    exec_backend = str(result.get("backend") or active.get("execution_backend") or "autopilot")
    base_ts = int(active.get("started_at") or session.get("last_wave_ts") or session.get("resumed_at") or session.get("started_at") or now_ts)
    elapsed_ms = max(0, (now_ts - base_ts) * 1000)
    wasted_ms = elapsed_ms if outcome in ("failed", "skipped") else 0
    in_tok, out_tok, saved_tok, is_est = extract_wave_tokens(result, cand, execution_backend=exec_backend)
    err_msg = str(result.get("error_msg") or (result.get("summary") if outcome == "failed" else "") or "")
    prob_type = str(result.get("problem_type") or "")
    raw_q_delta = result.get("quota_delta_pct")
    cur_q = (session.get("last_quota") or {}).get("remaining_pct")
    prev_q = session.get("prev_quota_pct")
    if raw_q_delta is not None and float(raw_q_delta) > 0:
        q_delta = float(raw_q_delta)
    elif isinstance(prev_q, (int, float)) and isinstance(cur_q, (int, float)) and float(prev_q) > float(cur_q):
        q_delta = round(float(prev_q) - float(cur_q), 2)
    else:
        q_delta = 0.0
    if isinstance(cur_q, (int, float)):
        session["prev_quota_pct"] = float(cur_q)
    session["last_wave_ts"], session["grill_me_completed"], session["grill_me_gaps"] = now_ts, True, []
    record_autopilot_event(
        "wave_complete", session=session, status="ok" if outcome == "completed" else outcome, ok=(outcome == "completed"),
        problem_type=prob_type, backend=exec_backend, domain=domain, wave_number=int(wave_num) if wave_num is not None else None,
        elapsed_ms=elapsed_ms, wasted_ms=wasted_ms, input_tokens=in_tok, output_tokens=out_tok, saved_tokens=saved_tok,
        is_estimated=is_est, error_msg=err_msg, meta={"delivery_mode": delivery_mode, "quota_delta_pct": q_delta},
    )
    if isinstance(actions.get("dev_deploy"), dict) and not actions["dev_deploy"].get("skipped"):
        dp = actions["dev_deploy"]
        record_autopilot_event("dev_deploy", session=session, status="ok" if dp.get("ok") else "failed", ok=bool(dp.get("ok")), backend=str(dp.get("mode") or "dev_deploy"), domain=domain, wave_number=int(wave_num) if wave_num is not None else None, error_msg="" if dp.get("ok") else str(dp.get("error") or dp.get("output_tail") or "")[:200])
    if isinstance(actions.get("automerge"), dict):
        am = actions["automerge"]
        record_autopilot_event("automerge", session=session, status="ok" if am.get("merged") else "skipped", ok=bool(am.get("ok")), backend="github", domain=domain, wave_number=int(wave_num) if wave_num is not None else None, meta={"merged": bool(am.get("merged")), "pr_number": result.get("pr_number")}, error_msg="" if am.get("ok") else str(am.get("reason") or ""))
    if isinstance(actions.get("proposal"), dict):
        pr = actions["proposal"]
        record_autopilot_event("proposal", session=session, status="ok" if pr.get("ok") else "failed", ok=bool(pr.get("ok")), backend="scrum_board", domain=domain, wave_number=int(wave_num) if wave_num is not None else None, error_msg="" if pr.get("ok") else str(pr.get("error") or ""))
    if isinstance(actions.get("rollback"), dict):
        rb = actions["rollback"]
        record_autopilot_event("rollback", session=session, status="rollback", ok=False, problem_type="wave_rollback", backend="git", domain=domain, wave_number=int(wave_num) if wave_num is not None else None, meta={"restored": len(rb.get("restored") or []), "removed": len(rb.get("removed") or [])}, error_msg=err_msg)
    accumulate_session_stats(session, outcome=outcome, elapsed_ms=elapsed_ms, wasted_ms=wasted_ms, input_tokens=in_tok, output_tokens=out_tok, saved_tokens=saved_tok, actions=actions, quota_delta_pct=q_delta)
    session["seen_titles"] = [*session.get("seen_titles", []), title][-60:]
    session["history"] = [*session.get("history", []), {"wave": wave_num, "title": title, "domain": domain, "delivery_mode": delivery_mode, "outcome": outcome, "elapsed_ms": elapsed_ms, "ts": now_ts}][-50:]
    session["active_wave"] = None
    _save_session(root, session)
    write_quotanap_handoff(root, session, completed=False, next_action="Continue next autopilot wave")
    return {"ok": True, "outcome": outcome, "actions": actions, "waves_completed": session["waves_completed"], "stats": summarize_session_stats(session)}


def stop_autopilot(cwd: str | Path, *, reason: str = "completed", force: bool = False, verbose: bool = False, conversation_id: str = "") -> dict[str, Any]:
    root = resolve_repo_root(cwd)
    session = load_autopilot_session(root, conversation_id=conversation_id)
    if not session:
        return {"ok": False, "error": "no_active_session"}
    now_ts = int(time.time())
    win = compute_duration_window(session, now_ts)
    if (
        not force
        and not session.get("dry_run")
        and session.get("mode") != "drain"
        and reason not in _EARLY_STOP_EXEMPT_REASONS
        and win["soft_min_end_ts"] > 0
        and now_ts < win["soft_min_end_ts"]
    ):
        return {
            "ok": False, "blocked": True, "status": "active", "reason": "below_min_duration_window",
            "requested_reason": reason, "elapsed_minutes": win["elapsed_min"],
            "min_duration_minutes": win["soft_min_min"], "remaining_to_min_minutes": win["remaining_to_min_min"],
            "window": win,
            "hint": "Early stop blocked before target window opens. Continue with CI verification, rotating module audits, tests, and UX/i18n waves (or pass force=True only on explicit user stop).",
        }
    reconciled = reconcile_unrecorded_git_waves(root, session, now_ts)
    session["status"], session["stop_reason"], session["stopped_at"] = "stopped", reason, now_ts
    st_sum = summarize_session_stats(session)
    _save_session(root, session)
    try:
        from autopilot_compact import clear_compact_markers

        clear_compact_markers(str(session.get("conversation_id") or conversation_id))
    except Exception as exc:  # noqa: BLE001
        logger.debug("Compact marker cleanup skipped: %s", exc)
    record_autopilot_event(
        "session_stop", session=session, status="ok", ok=True, backend="autopilot",
        elapsed_ms=max(0, (now_ts - int(win["started_at"])) * 1000),
        wasted_ms=int(st_sum["total_wasted_ms"]),
        meta={"stop_reason": reason, "waves_completed": st_sum["waves_completed"], "waves_failed": st_sum["waves_failed"], "quota_burned_pct": st_sum["quota_burned_pct"], "reconciled": bool(reconciled.get("reconciled"))},
    )
    write_quotanap_handoff(root, session, completed=(reason in ("completed", "duration_complete", "quota_burn_floor_reached", "no_roi_candidates_remaining")))
    _notify_telegram(f"Autopilot Finished · {root.name}", f"Reason: <code>{reason}</code>\nWaves ok: {st_sum['waves_completed']} · failed: {st_sum['waves_failed']} · skipped: {st_sum['waves_skipped']}\nSaved: ~{st_sum['saved_tokens']} tok · Rollbacks: {st_sum['rollbacks']}", allow=bool(session.get("allow_telegram", True)))
    return {"ok": True, "status": "stopped", "reason": reason, "stop_reason": reason, "elapsed_minutes": win["elapsed_min"], "stats": st_sum, "session": session if verbose else compact_session_view(session)}


def get_autopilot_status(cwd: str | Path = ".", *, verbose: bool = False, conversation_id: str = "") -> dict[str, Any]:
    session = load_autopilot_session(cwd, conversation_id=conversation_id)
    if not session:
        return {"ok": True, "active": False, "session": None}
    now = int(time.time())
    win = compute_duration_window(session, now)
    return {"ok": True, "active": session.get("status") == "active", "elapsed_minutes": win["elapsed_min"], "remaining_minutes": win["remaining_to_target_min"], "window": win, "stats": summarize_session_stats(session), "session": session if verbose else compact_session_view(session)}


def spawn_continuation_bridge(cwd: str | Path, session: dict[str, Any]) -> dict[str, Any]:
    ls_addr, csrf = os.environ.get("ANTIGRAVITY_LS_ADDRESS", "").strip(), os.environ.get("ANTIGRAVITY_CSRF_TOKEN", "").strip()
    if not ls_addr or not csrf:
        return {"ok": False, "method": "handoff_only", "reason": "no_conversation_service_env"}
    prompt = f"/autopilot resume (session {session.get('session_id')} in {cwd}; checkpoint .quotanap/handoff.json)"
    body = json.dumps({"title": f"Autopilot: {session.get('repo_name')}", "tags": ["autopilot"], "prompt": [{"text": prompt}]}).encode("utf-8")
    req = urllib.request.Request(f"http://{ls_addr}/product.v1.ConversationService/CreateConversation", data=body, headers={"Content-Type": "application/json", "Connect-Protocol-Version": "1", "x-antigravity-csrf-token": csrf}, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            return {"ok": 200 <= resp.status < 300, "method": "conversation_service", "status_code": resp.status}
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return {"ok": False, "method": "conversation_service", "error": str(exc)[:160]}

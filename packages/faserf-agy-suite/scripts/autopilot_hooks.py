"""PreInvocation and Stop lifecycle hooks for /autopilot and /quota-burn."""

from __future__ import annotations

import json
import logging
import re
import time
from pathlib import Path
from typing import Any

from autopilot_compact import has_pending_compact, spawn_idle_compact
from autopilot_config import (
    compute_duration_window,
    is_autopilot_prompt,
    merged_autopilot_config,
    parse_autopilot_args,
)
from autopilot_engine import (
    _save_session,
    get_autopilot_status,
    load_autopilot_session,
    next_autopilot_wave,
    spawn_continuation_bridge,
    start_autopilot,
    stop_autopilot,
    write_quotanap_handoff,
)
from autopilot_git_ci import resolve_gh_binary

logger = logging.getLogger("faserf_agy_suite.autopilot_hooks")
_DEPLOYED_SUITE_CLI = "python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py"


_BOOTSTRAP_SOURCE_LABELS: dict[str, str] = {
    "env": "env",
    "mcphub_infisical": "mcphub_infisical",
    "infisical_skipped": "infisical_skipped",
    "mcphub_error": "mcphub_error",
}


def _format_bootstrap_tag(started: dict[str, Any], session: dict[str, Any]) -> str:
    """Format allowlisted env-bootstrap metadata without forwarding raw dict fields."""
    info = started.get("env_bootstrap") or session.get("env_bootstrap") or {}
    if not isinstance(info, dict):
        return "Infisical=n/a resolved=0"
    safe_source = _BOOTSTRAP_SOURCE_LABELS.get(str(info.get("source") or "").strip(), "n/a")
    count = int(info.get("resolved_count") or 0)
    return f"Infisical={safe_source} resolved={count}"


def _extract_cwd(payload: dict[str, Any]) -> str:
    ws_paths = payload.get("workspacePaths") if isinstance(payload.get("workspacePaths"), list) else []
    return str(payload.get("cwd") or (ws_paths[0] if ws_paths else "") or payload.get("workspacePath") or ".").strip() or "."


def _format_grill_me_intake(session: dict[str, Any]) -> str:
    """Format mandatory pre-start /grill-me directive when scope/options need clarification."""
    gaps = [str(g) for g in (session.get("grill_me_gaps") or []) if str(g).strip()]
    gap_txt = ", ".join(gaps) if gaps else "scope_areas, domains, duration, delivery_policy, quality_bar"
    return (
        f"[AUTOPILOT PRE-START /GRILL-ME INTAKE · session={session.get('session_id')}]\n"
        f"- Before editing any files, run **1 concise `ask_question` round** (`(Recommended)` first option per question) "
        f"covering any unclear items from: `{gap_txt}` (skip facts already stated or verified from the repo).\n"
        f"- Align on: scope/surfaces, priority domains, target duration window (`±{session.get('duration_tolerance_minutes', 20)}m`), "
        f"delivery/deploy policy, and off-limits/quality bar.\n"
        f"- Once answered, execute autonomously through the full window with ZERO further questions during waves."
    )


def _format_wave_directive(wave: dict[str, Any], session: dict[str, Any], quota: dict[str, Any]) -> str:
    cand = wave.get("candidate") or {}
    sanity = wave.get("sanity") or {}
    focus = session.get("focus_areas") or []
    focus_line = f"- **Focus Areas:** `{', '.join(focus)}` (deep modernization + feature expansion)\n" if focus else ""
    now = int(time.time())
    win = compute_duration_window(session, now)
    phase = win["phase"]
    if phase == "main":
        pacing_rule = (
            f"- **Duration Window Rule (`main`):** Early `autopilot stop` is **engine-blocked** until `{win['soft_min_min']}m` "
            f"(`{win['remaining_to_min_min']}m` left before wrap-up). Never stop early — pivot across CI verification and rotating "
            f"module audits strictly inside requested domains (`{', '.join(session.get('domains') or [])}`).\n"
        )
    elif phase == "grace":
        pacing_rule = (
            f"- **Duration Window Rule (`grace`):** Finish, verify, commit, push, and record ONLY this active wave — "
            f"do NOT start new waves (`{win['remaining_to_hard_min']}m` hard grace left).\n"
        )
    else:
        pacing_rule = (
            f"- **Duration Window Rule (`{phase}`):** Wrap-up window open — finish P0/P1 & CI verification cleanly, "
            f"then call `autopilot stop` once pushed and green.\n"
        )
    return (
        f"[AUTOPILOT WAVE #{wave.get('wave_number')} · {session.get('mode', 'full')} · "
        f"quota={quota.get('remaining_pct')}% ({quota.get('band')}) · "
        f"elapsed={win['elapsed_min']}m / window={win['soft_min_min']}-{win['hard_max_min']}m "
        f"(target {win['target_min']}m ± {win['tolerance_min']}m) · phase={phase}]\n"
        f"- **Session:** `{session.get('session_id')}` (ZERO user questions during waves after pre-start /grill-me intake; use `gh` CLI or GitHub MCP for remote PR/CI checks)\n"
        f"{focus_line}"
        f"- **Domain:** `{cand.get('domain')}` | **Priority:** `{cand.get('priority')}` | "
        f"**Complexity:** `{sanity.get('complexity_tier')}` | **Sanity Score:** `{sanity.get('sanity_score')}`\n"
        f"- **Task:** {cand.get('title')}\n"
        f"- **Delivery Mode:** `{wave.get('delivery_mode')}` | **Backend:** `{wave.get('execution_backend')}` | "
        f"**Max Files:** `{wave.get('max_files')}`\n"
        f"- **Dirty Tree Rule:** Never stall on pre-existing uncommitted files — stage ONLY explicit wave files, or commit via a clean isolated git worktree under `/root/workspaces/.worktrees/`.\n"
        f"- **Lifecycle:** Analyze -> Implement -> Test -> 3-Lens Blind Check -> Document -> Atomic Commit (`faserf-hermes-agent[bot]`) "
        f"-> Push -> Safe Dev Deploy -> Record Wave (`{_DEPLOYED_SUITE_CLI} autopilot complete-wave` / MCP `suite_autopilot_complete_wave`).\n"
        f"{pacing_rule}"
        f"- **New Feature Rule:** `branch_pr_review` keeps PR open for human review; `board_proposal_only` writes Scrum proposal ONLY."
    )


def _invocation_num(payload: dict[str, Any]) -> int:
    try:
        return int(payload.get("invocationNum") or 0)
    except (TypeError, ValueError):
        return 0


def handle_pre_invocation_autopilot(
    prompt: str,
    payload: dict[str, Any],
    cfg: dict[str, Any],
) -> str | None:
    """Handle /autopilot and /quota-burn slash commands at PreInvocation."""
    if not is_autopilot_prompt(prompt):
        return None
    # Mid-turn tool-return continuations re-read the same USER_INPUT; never replay slash commands
    # (especially `/autopilot resume`, which would resurrect a freshly stopped session).
    if _invocation_num(payload) > 0:
        return None
    ap_cfg = merged_autopilot_config(cfg)
    if not ap_cfg.get("enabled", True):
        return "[faserf-agy-suite] /autopilot is disabled in config.json (modules.autopilot.enabled=false)."

    cwd = _extract_cwd(payload)
    conv_id = str(payload.get("conversationId") or "").strip()
    spec = parse_autopilot_args(prompt, default_cfg=ap_cfg)

    if spec["action"] == "status":
        st = get_autopilot_status(cwd, conversation_id=conv_id)
        return "[AUTOPILOT STATUS] " + json.dumps(st, ensure_ascii=False)[:900]
    if spec["action"] == "stop":
        res = stop_autopilot(cwd, reason="user_stopped", conversation_id=conv_id)
        return f"[AUTOPILOT STOPPED] reason={res.get('reason')} ok={res.get('ok')}"

    # Guard against PreInvocation re-reading the same /autopilot USER_INPUT from transcript on every turn/continuation.
    existing = load_autopilot_session(cwd, conversation_id=conv_id)
    if existing and conv_id:
        ex_conv = str(existing.get("conversation_id") or "").strip()
        ex_status = str(existing.get("status") or "").strip()
        if ex_conv == conv_id and ex_status in ("stopped", "completed") and spec["action"] == "start":
            prompt_clean = str(prompt or "").strip()
            ex_raw = str(existing.get("raw_prompt") or "").strip()
            ex_cmd = str(existing.get("command") or "").strip()
            if prompt_clean and prompt_clean in (ex_raw, ex_cmd):
                return None
    if existing and existing.get("status") == "active":
        ex_conv = str(existing.get("conversation_id") or "").strip()
        if not conv_id or not ex_conv or ex_conv == conv_id:
            if conv_id and not ex_conv:
                existing["conversation_id"] = conv_id
                try:
                    _save_session(cwd, existing)
                except OSError as exc:
                    logger.debug("Conversation ID backfill skipped: %s", exc)
            return None

    started = start_autopilot(cwd, prompt, conversation_id=conv_id)
    if not started.get("ok"):
        return f"[AUTOPILOT] Failed to start: {started.get('error')}"
    session = started.get("session") or {}
    nw = started.get("next_wave") or {}
    quota = started.get("quota") or session.get("last_quota") or {}
    sec_line = _format_bootstrap_tag(started, session)
    if nw.get("action") == "execute_wave" and nw.get("wave"):
        prefix = _format_grill_me_intake(session) + "\n\n" if session.get("grill_me_required") and not session.get("grill_me_completed") else ""
        return (
            f"{prefix}[AUTOPILOT ACTIVE · {sec_line} · pgvector_hits={started.get('memory_hits', session.get('memory_hits', 0))}]\n"
            + _format_wave_directive(nw["wave"], session, quota)
        )
    intake = _format_grill_me_intake(session) + "\n" if session.get("grill_me_required") and not session.get("grill_me_completed") else ""
    return (
        f"{intake}[AUTOPILOT] Session `{session.get('session_id')}` initialized ({sec_line}, quota={quota.get('remaining_pct')}% "
        f"{quota.get('band')}, next_action={nw.get('action')}, reason={nw.get('reason')})."
    )


_TASK_STARTED_RE = re.compile(r"Tool is running as a background task with task id:\s*([^\s\"'\\]+)")
_TASK_DONE_RE = re.compile(r'Task id "([^"]+)" finished|Task "([^"]+)" cancelled|Cancelled task\s+([^\s.,;]+)')
_SUBAGENT_CREATED_RE = re.compile(r'Created the following subagent.*?conversationId"\s*:\s*"([^"]+)"', re.S)
_SENDER_RE = re.compile(r"sender=([^\s\]]+)")


def _has_pending_timer_wait(payload: dict[str, Any]) -> bool:
    """Return True when the turn has a pending schedule timer, background task, or subagent."""
    if any(bool(payload.get(k)) for k in ("hasPendingTimers", "pendingTimers", "activeBackgroundTasks", "waitingForTimer")):
        return True
    tp = str(payload.get("transcriptPath") or "").strip()
    if not tp:
        return False
    p = Path(tp)
    if not p.is_file():
        return False
    try:
        size = p.stat().st_size
        with open(p, "rb") as fh:
            if size > 131072:
                fh.seek(size - 131072)
            tail = fh.read().decode("utf-8", errors="replace").splitlines()
        recent = [ln for ln in tail if ln.strip()][-200:]
        start_idx = 0
        for idx, line in enumerate(recent):
            try:
                obj = json.loads(line)
            except ValueError:
                continue
            if isinstance(obj, dict) and str(obj.get("type") or "") in ("USER_INPUT", "CHECKPOINT"):
                start_idx = idx + 1
        running_tasks: set[str] = set()
        pending_subagents: set[str] = set()
        untracked_schedule = False
        for line in recent[start_idx:]:
            try:
                obj = json.loads(line)
            except ValueError:
                continue
            if not isinstance(obj, dict):
                continue
            ev_type = str(obj.get("type") or "")
            content = str(obj.get("content") or "")
            if ev_type == "PLANNER_RESPONSE":
                tcs = obj.get("tool_calls")
                if isinstance(tcs, list) and any(isinstance(tc, dict) and str(tc.get("name") or "") == "schedule" for tc in tcs):
                    untracked_schedule = True
            elif ev_type == "SYSTEM_MESSAGE":
                for sm in _SENDER_RE.finditer(content):
                    sender = sm.group(1)
                    running_tasks.discard(sender)
                    pending_subagents.discard(sender)
                    if ("/task-" in sender or sender.startswith("task-")) and not running_tasks:
                        untracked_schedule = False
                for dm in _TASK_DONE_RE.finditer(content):
                    tid = dm.group(1) or dm.group(2) or dm.group(3)
                    running_tasks.discard(tid)
            else:
                for tm in _TASK_STARTED_RE.finditer(content):
                    running_tasks.add(tm.group(1))
                    untracked_schedule = False
                for dm in _TASK_DONE_RE.finditer(content):
                    running_tasks.discard(dm.group(1) or dm.group(2) or dm.group(3))
                if "Wait cancelled" in content:
                    untracked_schedule = False
                sm_sub = _SUBAGENT_CREATED_RE.search(content)
                if sm_sub:
                    pending_subagents.add(sm_sub.group(1))
        return bool(running_tasks or pending_subagents or untracked_schedule)
    except OSError as exc:
        logger.debug("Transcript timer tail check skipped: %s", exc)
    return False


def evaluate_autopilot_stop_continuation(
    payload: dict[str, Any],
    *,
    suite_cfg: dict[str, Any],
    live_discovery: bool = False,
) -> dict[str, Any] | None:
    """Continue active /autopilot waves cleanly on Stop hook (fast-path local, zero network timeout risk)."""
    if payload.get("isSubagent") or payload.get("subagent") or payload.get("parentConversationId"):
        return None
    ap_cfg = merged_autopilot_config(suite_cfg)
    if not ap_cfg.get("enabled", True):
        return None
    cwd = _extract_cwd(payload)
    if not Path(cwd).exists():
        return None
    payload_conv_id = str(payload.get("conversationId") or "").strip()
    session = load_autopilot_session(cwd, conversation_id=payload_conv_id)
    if not session or session.get("status") != "active":
        return None
    if _has_pending_timer_wait(payload):
        return None
    session_conv_id = str(session.get("conversation_id") or "").strip()
    if payload_conv_id and session_conv_id and payload_conv_id != session_conv_id:
        return None

    max_turn_waves = max(1, int(session.get("max_turn_waves") or ap_cfg.get("max_turn_waves", 25)))
    exec_num = int(payload.get("executionNum") or 0)
    conv_id = payload_conv_id or session_conv_id
    if conv_id and has_pending_compact(conv_id):
        return None

    if exec_num >= max_turn_waves:
        write_quotanap_handoff(cwd, session, completed=False, next_action="Continue after turn wave cap")
        gr = (suite_cfg.get("modules") or {}).get("guardrails") or {}
        if gr.get("auto_compact_headless", True) and conv_id:
            preserve = f"Preserve: Autopilot session {session.get('session_id')} on {session.get('repo_name')}, waves={session.get('waves_completed', 0)}, next=/autopilot resume"
            spawn_idle_compact(conv_id, preserve_text=preserve, resume_autopilot=True, cwd=cwd)
        else:
            spawn_continuation_bridge(cwd, session)
        return None

    now = int(time.time())
    win = compute_duration_window(session, now)
    deadline = int(win["deadline_ts"])
    stagnation = int(session.get("consecutive_no_progress") or 0)
    stag_limit = int(session.get("stagnation_limit") or 3)
    if stagnation >= stag_limit:
        stop_autopilot(cwd, reason="stagnation_circuit_breaker", force=True, conversation_id=conv_id)
        return None
    if win["phase"] == "expired" and not session.get("adaptive_extend"):
        stop_autopilot(cwd, reason="duration_complete", force=True, conversation_id=conv_id)
        return None

    cached_quota = session.get("last_quota") if isinstance(session.get("last_quota"), dict) else {}
    rem_pct = cached_quota.get("remaining_pct")
    floor_pct = float(session.get("burn_floor_pct") or 1.0)
    if session.get("mode") == "drain" and isinstance(rem_pct, (int, float)) and float(rem_pct) <= floor_pct:
        stop_autopilot(cwd, reason="quota_burn_floor_reached", force=True, conversation_id=conv_id)
        return None

    active_wave = session.get("active_wave") if isinstance(session.get("active_wave"), dict) else None
    if win["phase"] == "grace" and not session.get("adaptive_extend"):
        if not active_wave:
            stop_autopilot(cwd, reason="duration_complete", force=True, conversation_id=conv_id)
            return None
        return {
            "decision": "continue",
            "reason": (
                f"[AUTOPILOT GRACE WRAP-UP · {session.get('session_id')} · "
                f"{win['remaining_to_hard_min']}m hard grace left] Finish, verify, commit, push, and record ONLY active wave "
                f"#{active_wave.get('wave_number')} via `{_DEPLOYED_SUITE_CLI} autopilot complete-wave --cwd \"{cwd}\" --outcome completed` — do NOT start new waves."
            ),
        }

    if not live_discovery:
        if active_wave:
            directive = _format_wave_directive(active_wave, session, cached_quota)
            started_at = int(active_wave.get("started_at") or 0)
            wave_age_min = (now - started_at) / 60.0 if started_at > 0 else 0.0
            if wave_age_min >= 20.0:
                reminder = (
                    f"[REMINDER] Active wave #{active_wave.get('wave_number')} has been open {int(wave_age_min)}m — "
                    f"if already committed/merged, record it immediately via `{_DEPLOYED_SUITE_CLI} autopilot complete-wave --cwd \"{cwd}\" --outcome completed` "
                    f"before picking the next wave.\n"
                )
                directive = reminder + directive
            return {"decision": "continue", "reason": directive}
        focus = session.get("focus_areas") or []
        focus_txt = f" Focus: `{', '.join(focus)}`." if focus else ""
        window_note = (
            f"Early stop is **engine-blocked** until `{win['soft_min_min']}m` (`{win['remaining_to_min_min']}m` left); "
            f"continue rotating deep-audit waves strictly inside requested domains (no `/grill-me` until wrap-up)."
            if win["phase"] == "main"
            else "Wrap-up window open: finish P0/P1 & CI verification cleanly, then call `autopilot stop` and offer `/grill-me`."
        )
        return {
            "decision": "continue",
            "reason": (
                f"[AUTOPILOT CONTINUE · {session.get('session_id')} · elapsed={win['elapsed_min']}m / "
                f"window={win['soft_min_min']}-{win['hard_max_min']}m · phase={win['phase']} · "
                f"quota={rem_pct}% ({cached_quota.get('band') or 'cached'})]{focus_txt} "
                f"Run `suite_autopilot_next` (or `{_DEPLOYED_SUITE_CLI} autopilot next --cwd \"{cwd}\"`) "
                f"to pick the next wave, execute it (isolated worktree if tree is dirty), verify, commit & push, and record with `complete-wave`. "
                f"{window_note}"
            ),
        }

    nw = next_autopilot_wave(cwd, fast_hook=True, conversation_id=conv_id)
    if nw.get("action") == "execute_wave" and nw.get("wave"):
        return {"decision": "continue", "reason": _format_wave_directive(nw["wave"], session, nw.get("quota") or {})}
    if nw.get("action") in ("idle_wait", "skip") and (now < deadline) and stagnation < stag_limit:
        rem_min = max(1, round((deadline - now) / 60.0))
        gh_bin = resolve_gh_binary()
        stop_note = (
            f"Early stop is **engine-blocked** until `{win['soft_min_min']}m` — pivot to rotating module audits strictly inside requested domains (save `/grill-me` recap for window end)."
            if win["phase"] == "main"
            else "If genuinely ZERO high-ROI work remains, commit & push everything, call `suite_cli.py autopilot stop --reason no_roi_candidates_remaining`, report results, and offer `/grill-me`."
        )
        return {
            "decision": "continue",
            "reason": (
                f"[AUTOPILOT PIVOT · {rem_min}m remaining · phase={win['phase']} · reason={nw.get('reason')}] "
                f"Do NOT idle or stop yet — inspect CI/test health and run the next rotating audit wave inside requested domains. "
                f"Run `{_DEPLOYED_SUITE_CLI} autopilot next --cwd \"{cwd}\"` inside this turn for full CI/Scrum/critic discovery. "
                f"Use `{gh_bin}` for GitHub CLI and isolated worktrees if the working tree has unrelated dirty files. "
                f"{stop_note}"
            ),
        }
    return None

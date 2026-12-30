"""PreInvocation and Stop lifecycle hooks for /autopilot and /quota-burn."""

from __future__ import annotations

import json
import logging
import time
from pathlib import Path
from typing import Any

from autopilot_compact import spawn_idle_compact
from autopilot_config import (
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


def _format_wave_directive(wave: dict[str, Any], session: dict[str, Any], quota: dict[str, Any]) -> str:
    cand = wave.get("candidate") or {}
    sanity = wave.get("sanity") or {}
    focus = session.get("focus_areas") or []
    focus_line = f"- **Focus Areas:** `{', '.join(focus)}` (deep modernization + feature expansion)\n" if focus else ""
    now = int(time.time())
    rem_min = max(0, round((int(session.get("deadline_ts") or now) - now) / 60.0))
    return (
        f"[AUTOPILOT WAVE #{wave.get('wave_number')} · {session.get('mode', 'full')} · "
        f"quota={quota.get('remaining_pct')}% ({quota.get('band')}) · {rem_min}m remaining]\n"
        f"- **Session:** `{session.get('session_id')}` (ZERO user questions; NO ask_question during waves; use `gh` CLI or GitHub MCP for remote PR/CI checks)\n"
        f"{focus_line}"
        f"- **Domain:** `{cand.get('domain')}` | **Priority:** `{cand.get('priority')}` | "
        f"**Complexity:** `{sanity.get('complexity_tier')}` | **Sanity Score:** `{sanity.get('sanity_score')}`\n"
        f"- **Task:** {cand.get('title')}\n"
        f"- **Delivery Mode:** `{wave.get('delivery_mode')}` | **Backend:** `{wave.get('execution_backend')}` | "
        f"**Max Files:** `{wave.get('max_files')}`\n"
        f"- **Dirty Tree Rule:** Never stall on pre-existing uncommitted files — stage ONLY explicit wave files, or commit via a clean isolated git worktree under `/root/workspaces/.worktrees/`.\n"
        f"- **Lifecycle:** Analyze -> Implement -> Test -> 3-Lens Blind Check -> Document -> Atomic Commit (`faserf-hermes-agent[bot]`) "
        f"-> Push -> Safe Dev Deploy -> Record Wave (`{_DEPLOYED_SUITE_CLI} autopilot complete-wave` / MCP `suite_autopilot_complete_wave`).\n"
        f"- **Proactive Quality Rule:** Do NOT idle or stop early on minor blockers — think outside the box (architecture, security, edge cases, perf, UX, tests, docs) and pivot to the next high-ROI improvement. "
        f"ONLY finish early if there is genuinely NO high-ROI work left after committing & pushing everything cleanly — then report results and offer `/grill-me`.\n"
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
        st = get_autopilot_status(cwd)
        return "[AUTOPILOT STATUS] " + json.dumps(st, ensure_ascii=False)[:900]
    if spec["action"] == "stop":
        res = stop_autopilot(cwd, reason="user_stopped")
        return f"[AUTOPILOT STOPPED] reason={res.get('reason')} ok={res.get('ok')}"

    # Guard against PreInvocation re-reading the same /autopilot USER_INPUT from transcript on every turn/continuation.
    existing = load_autopilot_session(cwd)
    if existing and conv_id:
        ex_conv = str(existing.get("conversation_id") or "").strip()
        ex_status = str(existing.get("status") or "").strip()
        if ex_conv == conv_id and ex_status in ("stopped", "completed") and spec["action"] == "start":
            if str(existing.get("command") or "").strip() == str(prompt or "").strip():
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
        return f"[AUTOPILOT ACTIVE · {sec_line} · pgvector_hits={started.get('memory_hits', session.get('memory_hits', 0))}]\n" + _format_wave_directive(nw["wave"], session, quota)
    return (
        f"[AUTOPILOT] Session `{session.get('session_id')}` initialized ({sec_line}, quota={quota.get('remaining_pct')}% "
        f"{quota.get('band')}, next_action={nw.get('action')}, reason={nw.get('reason')})."
    )


def _has_pending_timer_wait(payload: dict[str, Any]) -> bool:
    """Return True when the turn just scheduled a wait timer or has pending timer metadata."""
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
            if size > 8192:
                fh.seek(size - 8192)
            tail = fh.read().decode("utf-8", errors="replace").splitlines()
        recent = [ln for ln in tail if ln.strip()][-3:]
        for line in reversed(recent):
            try:
                obj = json.loads(line)
            except ValueError:
                continue
            if not isinstance(obj, dict):
                continue
            ev_type = str(obj.get("type") or "")
            if ev_type == "SYSTEM_MESSAGE":
                return False
            tcs = obj.get("tool_calls")
            if isinstance(tcs, list):
                if any(isinstance(tc, dict) and str(tc.get("name") or "") == "schedule" for tc in tcs):
                    return True
                if tcs:
                    return False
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
    session = load_autopilot_session(cwd)
    if not session or session.get("status") != "active":
        return None
    if _has_pending_timer_wait(payload):
        return None
    payload_conv_id = str(payload.get("conversationId") or "").strip()
    session_conv_id = str(session.get("conversation_id") or "").strip()
    if payload_conv_id and session_conv_id and payload_conv_id != session_conv_id:
        return None

    max_turn_waves = max(1, int(session.get("max_turn_waves") or ap_cfg.get("max_turn_waves", 25)))
    exec_num = int(payload.get("executionNum") or 0)
    conv_id = str(payload.get("conversationId") or session.get("conversation_id") or "").strip()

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
    deadline = int(session.get("deadline_ts") or 0)
    stagnation = int(session.get("consecutive_no_progress") or 0)
    stag_limit = int(session.get("stagnation_limit") or 3)
    if stagnation >= stag_limit:
        stop_autopilot(cwd, reason="stagnation_circuit_breaker")
        return None
    if deadline and now >= deadline and not session.get("adaptive_extend"):
        stop_autopilot(cwd, reason="duration_complete")
        return None

    cached_quota = session.get("last_quota") if isinstance(session.get("last_quota"), dict) else {}
    rem_pct = cached_quota.get("remaining_pct")
    floor_pct = float(session.get("burn_floor_pct") or 1.0)
    if session.get("mode") == "drain" and isinstance(rem_pct, (int, float)) and float(rem_pct) <= floor_pct:
        stop_autopilot(cwd, reason="quota_burn_floor_reached")
        return None

    if not live_discovery:
        active_wave = session.get("active_wave") if isinstance(session.get("active_wave"), dict) else None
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
        rem_min = max(1, round((deadline - now) / 60.0)) if deadline else 0
        focus = session.get("focus_areas") or []
        focus_txt = f" Focus: `{', '.join(focus)}`." if focus else ""
        return {
            "decision": "continue",
            "reason": (
                f"[AUTOPILOT CONTINUE · {session.get('session_id')} · {rem_min}m remaining · "
                f"quota={rem_pct}% ({cached_quota.get('band') or 'cached'})]{focus_txt} "
                f"Run `suite_autopilot_next` (or `{_DEPLOYED_SUITE_CLI} autopilot next --cwd \"{cwd}\"`) "
                f"to pick the next high-ROI wave, execute it (isolated worktree if tree is dirty), verify, commit & push, and record with `complete-wave`. "
                f"ONLY stop early if genuinely ZERO high-ROI work remains after pushing everything cleanly — then call `autopilot stop --reason no_roi_candidates_remaining` and offer `/grill-me`."
            ),
        }

    nw = next_autopilot_wave(cwd, fast_hook=True)
    if nw.get("action") == "execute_wave" and nw.get("wave"):
        return {"decision": "continue", "reason": _format_wave_directive(nw["wave"], session, nw.get("quota") or {})}
    if nw.get("action") in ("idle_wait", "skip") and (now < deadline) and stagnation < stag_limit:
        rem_min = max(1, round((deadline - now) / 60.0))
        gh_bin = resolve_gh_binary()
        return {
            "decision": "continue",
            "reason": (
                f"[AUTOPILOT PIVOT · {rem_min}m remaining · reason={nw.get('reason')}] "
                f"Do NOT idle or stop yet — think outside the box and find the next high-ROI improvement (edge-case bugs, security hardening, test coverage gaps, perf/DRY refactors, UX/a11y polish, or docs drift). "
                f"Run `python3 packages/faserf-agy-suite/scripts/suite_cli.py autopilot next` inside this turn for full CI/Scrum/critic discovery. "
                f"Use `{gh_bin}` for GitHub CLI and isolated worktrees if the working tree has unrelated dirty files. "
                f"If genuinely ZERO high-ROI work remains, commit & push everything, call `suite_cli.py autopilot stop --reason no_roi_candidates_remaining`, report results, and offer `/grill-me`."
            ),
        }
    return None

"""PreInvocation and Stop lifecycle hooks for /autopilot and /quota-burn."""

from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Any

from autopilot_compact import spawn_idle_compact
from autopilot_config import is_autopilot_prompt, merged_autopilot_config
from autopilot_engine import (
    get_autopilot_status,
    load_autopilot_session,
    next_autopilot_wave,
    spawn_continuation_bridge,
    start_autopilot,
    stop_autopilot,
    write_quotanap_handoff,
)

logger = logging.getLogger("faserf_agy_suite.autopilot_hooks")


def _extract_cwd(payload: dict[str, Any]) -> str:
    ws_paths = payload.get("workspacePaths") if isinstance(payload.get("workspacePaths"), list) else []
    return str(payload.get("cwd") or (ws_paths[0] if ws_paths else "") or payload.get("workspacePath") or ".").strip() or "."


def _format_wave_directive(wave: dict[str, Any], session: dict[str, Any], quota: dict[str, Any]) -> str:
    cand = wave.get("candidate") or {}
    sanity = wave.get("sanity") or {}
    focus = session.get("focus_areas") or []
    focus_line = f"- **Focus Areas:** `{', '.join(focus)}` (deep modernization + feature expansion)\n" if focus else ""
    return (
        f"[AUTOPILOT WAVE #{wave.get('wave_number')} · {session.get('mode', 'full')} · "
        f"quota={quota.get('remaining_pct')}% ({quota.get('band')})]\n"
        f"- **Session:** `{session.get('session_id')}` (ZERO user questions; NO ask_question; resolve safely)\n"
        f"{focus_line}"
        f"- **Domain:** `{cand.get('domain')}` | **Priority:** `{cand.get('priority')}` | "
        f"**Complexity:** `{sanity.get('complexity_tier')}` | **Sanity Score:** `{sanity.get('sanity_score')}`\n"
        f"- **Task:** {cand.get('title')}\n"
        f"- **Delivery Mode:** `{wave.get('delivery_mode')}` | **Backend:** `{wave.get('execution_backend')}` | "
        f"**Max Files:** `{wave.get('max_files')}`\n"
        f"- **Lifecycle:** Analyze -> Implement -> Test -> 3-Lens Blind Check -> Document -> Atomic Commit (`faserf-hermes-agent[bot]`) "
        f"-> Push -> Safe Dev Deploy -> Record Wave (`suite_cli.py autopilot complete-wave` / MCP `suite_autopilot_complete_wave`).\n"
        f"- **New Feature Rule:** `branch_pr_review` keeps PR open for human review; `board_proposal_only` writes Scrum proposal ONLY."
    )


def handle_pre_invocation_autopilot(
    prompt: str,
    payload: dict[str, Any],
    cfg: dict[str, Any],
) -> str | None:
    """Handle /autopilot and /quota-burn slash commands at PreInvocation."""
    if not is_autopilot_prompt(prompt):
        return None
    ap_cfg = merged_autopilot_config(cfg)
    if not ap_cfg.get("enabled", True):
        return "[faserf-agy-suite] /autopilot is disabled in config.json (modules.autopilot.enabled=false)."

    cwd = _extract_cwd(payload)
    conv_id = str(payload.get("conversationId") or "").strip()
    low = prompt.strip().lower()

    if " status" in low and len(low.split()) <= 2:
        st = get_autopilot_status(cwd)
        return "[AUTOPILOT STATUS] " + json.dumps(st, ensure_ascii=False)[:900]
    if any(tok in low for tok in (" stop", " cancel")) and len(low.split()) <= 2:
        res = stop_autopilot(cwd, reason="user_stopped")
        return f"[AUTOPILOT STOPPED] reason={res.get('reason')} ok={res.get('ok')}"

    started = start_autopilot(cwd, prompt, conversation_id=conv_id)
    if not started.get("ok"):
        return f"[AUTOPILOT] Failed to start: {started.get('error')}"
    session = started.get("session") or {}
    nw = started.get("next_wave") or {}
    quota = started.get("quota") or {}
    secrets = started.get("secrets") or {}
    sec_line = f"Infisical={secrets.get('source')} resolved={len(secrets.get('resolved_keys') or [])}"
    if nw.get("action") == "execute_wave" and nw.get("wave"):
        return f"[AUTOPILOT ACTIVE · {sec_line} · pgvector_hits={started.get('memory_hits', 0)}]\n" + _format_wave_directive(nw["wave"], session, quota)
    return (
        f"[AUTOPILOT] Session `{session.get('session_id')}` initialized ({sec_line}, quota={quota.get('remaining_pct')}% "
        f"{quota.get('band')}, next_action={nw.get('action')}, reason={nw.get('reason')})."
    )


def evaluate_autopilot_stop_continuation(
    payload: dict[str, Any],
    *,
    suite_cfg: dict[str, Any],
) -> dict[str, Any] | None:
    """Continue active /autopilot waves cleanly on Stop hook (or handoff + auto-compact)."""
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

    max_turn_waves = max(1, int(session.get("max_turn_waves") or ap_cfg.get("max_turn_waves", 8)))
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

    nw = next_autopilot_wave(cwd)
    if nw.get("action") == "execute_wave" and nw.get("wave"):
        return {"decision": "continue", "reason": _format_wave_directive(nw["wave"], session, nw.get("quota") or {})}
    return None

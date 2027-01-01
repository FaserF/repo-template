#!/usr/bin/env python3
"""Fail-open PreToolUse/PostToolUse tracker updating the live Cyber-Orb mascot state."""

from __future__ import annotations

import json
import logging
import re
import sys
import time
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from config_store import load_config  # noqa: E402
from mascot_state import (  # noqa: E402
    TOOL_HOLD_MS,
    map_tool_to_action,
    read_mascot_state,
    write_mascot_state,
)

logger = logging.getLogger("faserf_agy_suite.hook_mascot_tracker")


def _extract_tool_name(payload: dict[str, Any]) -> str:
    tool_call = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
    tool_obj = payload.get("tool") if isinstance(payload.get("tool"), dict) else {}
    step_obj = payload.get("step") if isinstance(payload.get("step"), dict) else {}
    return str(
        tool_call.get("name")
        or payload.get("tool_name")
        or payload.get("toolName")
        or tool_obj.get("name")
        or step_obj.get("toolName")
        or ""
    )


def _extract_tool_args(payload: dict[str, Any]) -> dict[str, Any]:
    tool_call = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
    args = tool_call.get("args") or payload.get("tool_input") or payload.get("toolInput")
    return args if isinstance(args, dict) else {}


def _is_enabled() -> bool:
    try:
        theme = (load_config().get("modules") or {}).get("theme") or {}
        return bool(theme.get("enabled", True) and theme.get("live_mascot", True))
    except Exception as exc:  # noqa: BLE001
        logger.debug("Ignoring config error in mascot tracker: %s", exc)
        return False


def track_event(payload: dict[str, Any], event_override: str = "") -> None:
    """Update mascot state for AGY lifecycle hook payloads (fail-open)."""
    if not _is_enabled():
        return
    event_name = str(payload.get("hookEventName") or event_override or "")
    tool_name = _extract_tool_name(payload)
    conv_id = str(payload.get("conversationId") or "")
    now_ms = int(time.time() * 1000)

    if event_name == "SessionStart":
        if payload.get("isSubagent") or payload.get("subagent") or payload.get("parentConversationId"):
            return
        write_mascot_state({"act": "idle", "detail": "ready", "toolName": "", "subagentCount": 0}, conv_id)
    elif event_name == "PreInvocation":
        prev = read_mascot_state(conv_id)
        age_ms = now_ms - int(prev.get("updatedAt") or 0)
        keep_tool = prev.get("act") not in {"", "idle", "done", "waiting", "thinking"} and age_ms < 3000
        if keep_tool:
            write_mascot_state({"thinkAfter": now_ms + TOOL_HOLD_MS}, conv_id)
        else:
            write_mascot_state({"act": "thinking", "detail": "thinking in zero-G...", "toolName": ""}, conv_id)
    elif event_name == "PreToolUse":
        mapped = map_tool_to_action(tool_name, _extract_tool_args(payload))
        prev = read_mascot_state(conv_id)
        next_sub = (
            min(5, max(2, int(prev.get("subagentCount") or 0) + 1))
            if mapped.get("bumpSubagent")
            else int(prev.get("subagentCount") or 0)
        )
        write_mascot_state(
            {
                "act": mapped["act"],
                "detail": mapped["detail"],
                "toolName": tool_name,
                "subagentCount": next_sub,
            },
            conv_id,
        )
    elif event_name == "PostToolUse":
        prev = read_mascot_state(conv_id)
        is_sub = bool(re.search(r"(subagent|swarm)", tool_name, re.IGNORECASE))
        has_err = bool(payload.get("error"))
        patch: dict[str, Any] = {
            "detail": f"error in {tool_name or 'tool'}" if has_err else (f"finished {tool_name}" if tool_name else prev["detail"]),
            "subagentCount": max(0, int(prev.get("subagentCount") or 1) - 1) if is_sub else int(prev.get("subagentCount") or 0),
        }
        if has_err:
            patch["act"] = "error"
        write_mascot_state(patch, conv_id)
    elif event_name == "Compacting":
        write_mascot_state({"act": "compacting", "detail": "compaction checkpoint", "toolName": ""}, conv_id)
    elif event_name == "Stop":
        if payload.get("terminationReason") == "ERROR" or payload.get("error"):
            write_mascot_state({"act": "error", "detail": "stopped on error", "toolName": "", "subagentCount": 0}, conv_id)
        elif payload.get("fullyIdle") is False:
            write_mascot_state({"act": "waiting", "detail": "background task running...", "toolName": ""}, conv_id)
        else:
            write_mascot_state({"act": "done", "detail": "task complete", "toolName": "", "subagentCount": 0}, conv_id)


def notify_mascot_event(event_name: str, payload: dict[str, Any]) -> None:
    """Best-effort wrapper called by other lifecycle hooks (never raises)."""
    try:
        track_event(payload, event_override=event_name)
    except Exception as exc:  # noqa: BLE001
        logger.debug("Ignoring mascot notify error (%s): %s", event_name, exc)


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
        if isinstance(payload, dict):
            track_event(payload, sys.argv[1] if len(sys.argv) > 1 else "")
    except Exception as exc:  # noqa: BLE001
        logger.debug("Mascot tracker hook failed open: %s", exc)
    print("{}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

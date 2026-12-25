#!/usr/bin/env python3
"""Antigravity PreToolUse hook: one-time nudge after >3 blind reads without vector search."""

from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from vector_client import load_config  # noqa: E402

_BLIND_THRESHOLD = 4
_EXPLORE_TOOLS = {"read_file", "grep_search", "find_by_name", "run_command"}


def _state_path(payload: dict) -> Path | None:
    art = str(payload.get("artifactDirectoryPath") or "").strip()
    if not art:
        return None
    p = Path(art) / "scratch" / ".vector_hook_state.json"
    p.parent.mkdir(parents=True, exist_ok=True)
    return p


def _load_state(path: Path | None) -> dict:
    if path is None or not path.is_file():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _save_state(path: Path | None, state: dict) -> None:
    if path is None:
        return
    try:
        path.write_text(json.dumps(state, ensure_ascii=False), encoding="utf-8")
    except OSError as exc:
        sys.stderr.write(f"hook_pre_tool_nudge: failed to persist state: {exc}\n")


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except (OSError, ValueError):
        print('{"decision": "allow"}')
        return 0

    cfg = load_config()
    if not cfg.query_enabled or not cfg.is_db_configured:
        print('{"decision": "allow"}')
        return 0

    tool = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
    t_name = str(tool.get("name") or "")
    t_args = tool.get("args") if isinstance(tool.get("args"), dict) else {}
    if t_name not in _EXPLORE_TOOLS:
        print('{"decision": "allow"}')
        return 0

    st_path = _state_path(payload)
    state = _load_state(st_path)
    conv_id = str(payload.get("conversationId") or "default")
    conv_state = state.get(conv_id) if isinstance(state.get(conv_id), dict) else {}

    if t_name == "run_command" and "agy-vector-query" in str(
        t_args.get("CommandLine") or ""
    ):
        conv_state["vector_searched"] = True
        state[conv_id] = conv_state
        _save_state(st_path, state)
        from telemetry_store import record_event

        record_event(category="vector", action="search_hit", backend="pgvector", status="ok", ok=True, saved_tokens=1200, is_estimated=True)
        print('{"decision": "allow"}')
        return 0

    if conv_state.get("vector_searched") or conv_state.get("nudged"):
        print('{"decision": "allow"}')
        return 0

    reads = int(conv_state.get("blind_reads") or 0) + 1
    conv_state["blind_reads"] = reads
    if reads >= _BLIND_THRESHOLD:
        conv_state["nudged"] = True
        state[conv_id] = conv_state
        _save_state(st_path, state)
        from telemetry_store import record_event

        record_event(category="vector", action="nudge", backend="pgvector", status="ok", ok=True, saved_tokens=0, is_estimated=True)
        print(
            json.dumps(
                {
                    "decision": "allow",
                    "reason": (
                        "Tip (Vector-First): Before reading more files blindly, consider running "
                        '`agy-vector-query "<topic>"` to reuse prior solutions & save tokens.'
                    ),
                },
                ensure_ascii=False,
            )
        )
        return 0

    state[conv_id] = conv_state
    _save_state(st_path, state)
    print('{"decision": "allow"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

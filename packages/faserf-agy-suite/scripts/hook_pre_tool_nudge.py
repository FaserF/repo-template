#!/usr/bin/env python3
"""Antigravity PreToolUse hook: safety command/reviewer guardrails + vector-first nudge."""

from __future__ import annotations

import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from command_rules import (  # noqa: E402
    evaluate_command,
    evaluate_reviewer_or_swarm_call,
    extract_git_commit_cwd,
)
from config_store import load_config as load_suite_config  # noqa: E402
from quality_guards import check_staged_commit_gate  # noqa: E402
from vector_client import load_config  # noqa: E402
from workspace_state import resolve_repo_root  # noqa: E402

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

    tool = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
    t_name = str(tool.get("name") or "")
    t_args = tool.get("args") if isinstance(tool.get("args"), dict) else {}

    suite_cfg = load_suite_config(include_env=False)
    gr = suite_cfg.get("modules", {}).get("guardrails", {})
    ws_paths = payload.get("workspacePaths") if isinstance(payload.get("workspacePaths"), list) else []
    cwd = str(payload.get("cwd") or (ws_paths[0] if ws_paths else "") or payload.get("workspacePath") or "")

    if t_name == "run_command" and gr.get("command_guard_enabled", True):
        cmd_line = str(t_args.get("CommandLine") or "")
        br_cfg = suite_cfg.get("modules", {}).get("build_runners", {})
        enforce_bq = bool(br_cfg.get("enabled", True) and br_cfg.get("enforce_queue", True))
        verdict = evaluate_command(
            cmd_line,
            protocol_413_guard_enabled=bool(gr.get("protocol_413_guard_enabled", True)),
            pull_rebase_nudge_enabled=bool(gr.get("pull_rebase_nudge_enabled", True)),
            enforce_build_queue=enforce_bq,
        )
        if verdict and verdict.get("decision") in ("deny", "force_ask"):
            print(json.dumps(verdict, ensure_ascii=False))
            return 0
        if gr.get("pre_commit_gate_enabled", True):
            commit_dir = extract_git_commit_cwd(cmd_line, cwd)
            if commit_dir and commit_dir.exists():
                issues = check_staged_commit_gate(resolve_repo_root(str(commit_dir)))
                if issues:
                    reason = "[faserf-agy-suite Pre-Commit Gate] Fix staged violations before committing:\n" + "\n".join(
                        f"- {i}" for i in issues
                    )
                    print(json.dumps({"decision": "deny", "reason": reason}, ensure_ascii=False))
                    return 0
        if verdict and verdict.get("reason"):
            print(json.dumps(verdict, ensure_ascii=False))
            return 0

    if t_name in ("invoke_subagent", "swarm"):
        verdict = evaluate_reviewer_or_swarm_call(
            t_name,
            t_args,
            cwd=cwd,
            reviewer_gate_enabled=bool(gr.get("reviewer_gate_enabled", False)),
            require_explicit_swarm_model=bool(gr.get("require_explicit_swarm_model", False)),
        )
        if verdict:
            print(json.dumps(verdict, ensure_ascii=False))
            return 0
        print('{"decision": "allow"}')
        return 0

    cfg = load_config()
    if not cfg.query_enabled or not cfg.is_db_configured:
        print('{"decision": "allow"}')
        return 0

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

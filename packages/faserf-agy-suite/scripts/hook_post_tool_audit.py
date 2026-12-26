#!/usr/bin/env python3
"""Antigravity PostToolUse hook: redacted audit log & test execution telemetry tagging."""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from config_store import load_config  # noqa: E402
from quality_guards import check_single_file  # noqa: E402
from suite_logger import log_event  # noqa: E402
from telemetry_store import record_event  # noqa: E402
from workspace_state import resolve_repo_root  # noqa: E402

_TEST_CMD_RE = re.compile(
    r"\b(?:pytest|vitest|jest|npm\s+test|pnpm\s+test|yarn\s+test|node\s+--test|cargo\s+test|go\s+test|dotnet\s+test|gradle\w*\s+test|ruff\s+check)\b",
    re.IGNORECASE,
)
_SECRET_ASSIGN_RE = re.compile(
    r"(?i)(\b(?:token|secret|password|passwd|pwd|api[_-]?key|authorization)\s*[:=]\s*(?:bearer\s+)?)([^\s\"';&|]+)"
)
_KNOWN_TOKEN_RE = re.compile(
    r"\b(?:gh[pousr]_[A-Za-z0-9_]{20,}|github_pat_[A-Za-z0-9_]{20,}|glpat-[A-Za-z0-9_-]{20,}|sk-[A-Za-z0-9_-]{20,}|eyJ[A-Za-z0-9_-]+\.eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)\b"
)


def redact_command(text: str, max_chars: int = 240) -> str:
    """Redact credentials/tokens from shell commands before persisting audit logs."""
    cleaned = _SECRET_ASSIGN_RE.sub(r"\1[REDACTED]", str(text or ""))
    cleaned = _KNOWN_TOKEN_RE.sub("[REDACTED]", cleaned)
    return cleaned[:max_chars]


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except (OSError, ValueError):
        print("{}")
        return 0

    if not isinstance(payload, dict):
        print("{}")
        return 0

    cfg = load_config(include_env=False)
    gr = cfg.get("modules", {}).get("guardrails", {})
    if not gr.get("post_tool_audit_enabled", True):
        print("{}")
        return 0

    tool = payload.get("toolCall") if isinstance(payload.get("toolCall"), dict) else {}
    t_name = str(tool.get("name") or "").strip()
    t_args = tool.get("args") if isinstance(tool.get("args"), dict) else {}
    conv_id = str(payload.get("conversationId") or "default")[:64]

    if t_name == "run_command":
        cmd = redact_command(str(t_args.get("CommandLine") or ""))
        is_test = bool(_TEST_CMD_RE.search(cmd))
        log_event("info", "post_tool_audit", f"run_command ({'test' if is_test else 'shell'}): {cmd}", context={"conv_id": conv_id, "is_test": is_test})
        if is_test:
            record_event(category="verify", action="test_run", backend="local", status="ok", ok=True, meta={"cmd": cmd[:120]})
    elif t_name in ("edit_file", "write_file"):
        path = str(t_args.get("Path") or "")[:300]
        log_event("debug", "post_tool_audit", f"{t_name}: {Path(path).name if path else '?'}", context={"conv_id": conv_id})
        if path and not payload.get("error") and gr.get("post_edit_guard_enabled", True):
            fp = Path(path)
            ws_paths = payload.get("workspacePaths") if isinstance(payload.get("workspacePaths"), list) else []
            cwd = str(payload.get("cwd") or (ws_paths[0] if ws_paths else "") or fp.parent)
            root = resolve_repo_root(cwd) if cwd and Path(cwd).exists() else fp.parent
            issues = check_single_file(fp, root)
            if issues:
                log_event("warning", "post_edit_guard", f"{len(issues)} issue(s) in {fp.name}", context={"conv_id": conv_id})
                msg = f"Saved {fp.name} with [faserf-agy-suite ADVISORY WARNING]:\n" + "\n".join(f"- {i}" for i in issues)
                print(json.dumps({"overwriteResult": msg}, ensure_ascii=False))
                return 0

    print("{}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

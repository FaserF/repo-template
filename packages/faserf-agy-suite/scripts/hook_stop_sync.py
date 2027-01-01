#!/usr/bin/env python3
"""Antigravity Stop hook: diff/ADR quality gate (2x loop-breaker) + async pgvector sync."""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from config_store import load_config as load_suite_cfg  # noqa: E402
from quality_guards import check_working_tree_stop_gate  # noqa: E402
from vector_client import load_config  # noqa: E402
from workspace_state import resolve_repo_root  # noqa: E402

_BANNED_DIFF_RULES: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("focused test (.only)", re.compile(r"\b(?:it|test|describe|context|suite|specify)\.only\s*\(")),
    ("skipped test (.skip)", re.compile(r"\b(?:it|test|describe|context|suite|specify)\.skip\s*\(")),
    ("Rust ignored test (#[ignore])", re.compile(r"#\[\s*ignore\b")),
    ("Go skipped test (t.Skip)", re.compile(r"\bt\.Skip(?:f|Now)?\s*\(")),
    ("TypeScript suppression (@ts-ignore/@ts-nocheck)", re.compile(r"@ts-(?:ignore|nocheck)\b")),
    ("ESLint suppression (eslint-disable)", re.compile(r"\beslint-disable\b")),
    ("Go nolint without reason", re.compile(r"//\s*nolint(?::[^\s/]+)?\s*$")),
    ("Unresolved TODO/FIXME in new code", re.compile(r"(?://|#|/\*)\s*(?:TODO|FIXME)\b")),
)


def check_decision_indexes(root: Path) -> list[str]:
    """Ensure every docs/adr/ADR-NNN*.md and docs/bdr/BDR-NNN*.md is indexed in INDEX.md."""
    issues: list[str] = []
    specs = (
        (root / "docs" / "adr", re.compile(r"^ADR-\d+.*\.md$", re.IGNORECASE), "docs/adr/INDEX.md"),
        (root / "docs" / "bdr", re.compile(r"^BDR-\d+.*\.md$", re.IGNORECASE), "docs/bdr/INDEX.md"),
    )
    for folder, pat, label in specs:
        if not folder.is_dir():
            continue
        files = sorted(f.name for f in folder.iterdir() if f.is_file() and pat.match(f.name))
        if not files:
            continue
        idx_file = folder / "INDEX.md"
        if not idx_file.is_file():
            issues.append(f"Missing {label} while decision files exist: {', '.join(files[:5])}")
            continue
        idx_text = idx_file.read_text(encoding="utf-8", errors="replace")
        for fname in files:
            m = re.match(r"^(ADR|BDR)-\d+", fname, re.IGNORECASE)
            doc_id = m.group(0) if m else fname
            id_re = re.compile(rf"(?<![A-Z0-9-]){re.escape(doc_id)}(?![0-9])", re.IGNORECASE)
            if fname not in idx_text and not id_re.search(idx_text):
                issues.append(f"Unindexed decision file: {fname} missing from {label}")
    return issues


def scan_diff_hygiene(diff_text: str) -> list[str]:
    """Scan added unified diff lines (excluding .md/.txt) for banned test shortcuts & suppressions."""
    findings: list[str] = []
    current_file = ""
    in_hunk = False
    for line in diff_text.splitlines():
        if line.startswith("diff --git "):
            current_file = ""
            in_hunk = False
            continue
        if not in_hunk:
            if line.startswith("@@"):
                in_hunk = True
            elif line.startswith("+++ "):
                target = line[4:].rstrip("\t")
                current_file = target[2:] if target.startswith("b/") else ""
            continue
        if not line.startswith("+") or line.startswith("+++"):
            continue
        if re.search(r"\.(?:md|markdown|txt)$", current_file, re.IGNORECASE):
            continue
        added = line[1:]
        for name, rx in _BANNED_DIFF_RULES:
            if rx.search(added):
                findings.append(f"{current_file}: {name} -> `{added.strip()[:100]}`")
                if len(findings) >= 10:
                    return findings
    return findings


def _git_working_diff(root: Path) -> str:
    if not (root / ".git").exists():
        return ""
    try:
        res = subprocess.run(
            ["git", "diff", "-U0", "HEAD"],
            cwd=str(root),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=3,
            check=False,
        )
        return res.stdout if res.returncode == 0 else ""
    except (OSError, subprocess.SubprocessError):
        return ""


def evaluate_stop_gate(payload: dict[str, Any], *, suite_cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Evaluate ADR/BDR index & diff hygiene checks with loop-breaker cap."""
    if payload.get("isSubagent") or payload.get("subagent") or payload.get("parentConversationId"):
        return {"decision": "allow"}
    if str(payload.get("terminationReason") or "") not in ("NO_TOOL_CALL", ""):
        return {"decision": "allow"}
    active_cfg = suite_cfg or load_suite_cfg(include_env=False)
    gr = active_cfg.get("modules", {}).get("guardrails", {})
    if not gr.get("stop_gate_enabled", True):
        return {"decision": "allow"}

    max_blocks = max(1, int(gr.get("stop_gate_max_blocks") or 2))
    exec_num = payload.get("executionNum")
    loop_break = bool(payload.get("continuationActive")) or (isinstance(exec_num, int) and exec_num >= max_blocks)

    ws_paths = payload.get("workspacePaths") if isinstance(payload.get("workspacePaths"), list) else []
    cwd = str(payload.get("cwd") or (ws_paths[0] if ws_paths else "") or payload.get("workspacePath") or "").strip()
    if not cwd or not Path(cwd).exists():
        return {"decision": "allow"}

    root = resolve_repo_root(cwd)
    issues = check_decision_indexes(root)
    diff_text = _git_working_diff(root)
    if len(diff_text.encode("utf-8", errors="ignore")) <= 16_777_216:
        issues.extend(scan_diff_hygiene(diff_text))
    for item in check_working_tree_stop_gate(root):
        if item not in issues:
            issues.append(item)
    issues = issues[:15]

    if not issues:
        return {"decision": "allow"}

    summary = "[faserf-agy-suite Stop Gate] Resolve before finishing:\n" + "\n".join(f"- {i}" for i in issues)
    if loop_break:
        sys.stderr.write(f"{summary}\n")
        return {"decision": "allow"}
    return {"decision": "continue", "reason": summary}


def _spawn_background_syncs(payload: dict[str, Any], suite_cfg: dict[str, Any]) -> None:
    cfg = load_config()
    try:
        t_pg = (suite_cfg.get("modules") or {}).get("telemetry", {}).get("pg_sync", True)
        if t_pg and cfg.is_db_configured:
            subprocess.Popen(  # noqa: S603
                [sys.executable, str(Path(__file__).resolve().parent / "telemetry_pg_sync.py")],
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                start_new_session=True,
                env=os.environ.copy(),
            )
    except OSError as exc:
        sys.stderr.write(f"[hook_stop_sync] telemetry sync spawn skipped: {exc}\n")

    if not cfg.sync_enabled or not cfg.is_db_configured:
        return
    conv_id = str(payload.get("conversationId") or "").strip()
    transcript = str(payload.get("transcriptPath") or "").strip()
    if not conv_id:
        return
    sync_bin = shutil.which("agy-vector-sync")
    cmd = [sync_bin, "--conversation-id", conv_id] if sync_bin else [sys.executable, str(Path(__file__).resolve().parent / "cli_sync.py"), "--conversation-id", conv_id]
    if transcript:
        cmd.extend(["--transcript", transcript])
    try:
        subprocess.Popen(  # noqa: S603
            cmd,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.DEVNULL,
            stderr=subprocess.DEVNULL,
            start_new_session=True,
            env=os.environ.copy(),
        )
    except OSError as exc:
        sys.stderr.write(f"[hook_stop_sync] vector sync spawn skipped: {exc}\n")


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except (OSError, ValueError):
        print('{"decision": "allow"}')
        return 0
    if not isinstance(payload, dict):
        print('{"decision": "allow"}')
        return 0
    from hook_mascot_tracker import notify_mascot_event

    if str(payload.get("terminationReason") or "") not in ("NO_TOOL_CALL", ""):
        notify_mascot_event("Stop", payload)
        print('{"decision": "allow"}')
        return 0

    suite_cfg = load_suite_cfg(include_env=False)
    try:
        from autopilot_hooks import evaluate_autopilot_stop_continuation

        ap_cont = evaluate_autopilot_stop_continuation(payload, suite_cfg=suite_cfg)
        if ap_cont and ap_cont.get("decision") == "continue":
            print(json.dumps(ap_cont, ensure_ascii=False))
            return 0
    except Exception as exc:
        sys.stderr.write(f"[hook_stop_sync] autopilot continuation skipped: {exc}\n")
    gate = evaluate_stop_gate(payload, suite_cfg=suite_cfg)
    if gate.get("decision") == "continue":
        print(json.dumps(gate, ensure_ascii=False))
        return 0

    notify_mascot_event("Stop", payload)
    if not payload.get("continuationActive"):
        _spawn_background_syncs(payload, suite_cfg)
    print('{"decision": "allow"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Antigravity Stop hook: asynchronously spawn opt-in chat distillation & pgvector sync."""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from vector_client import load_config  # noqa: E402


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

    cfg = load_config()
    if payload.get("continuationActive"):
        print('{"decision": "allow"}')
        return 0
    if str(payload.get("terminationReason") or "") not in ("NO_TOOL_CALL", ""):
        print('{"decision": "allow"}')
        return 0

    # Best-effort non-blocking redacted telemetry sync to PG when configured.
    try:
        from config_store import load_config as load_suite_cfg

        t_pg = (load_suite_cfg(include_env=False).get("modules") or {}).get("telemetry", {}).get("pg_sync", True)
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
        print('{"decision": "allow"}')
        return 0

    conv_id = str(payload.get("conversationId") or "").strip()
    transcript = str(payload.get("transcriptPath") or "").strip()
    if not conv_id:
        print('{"decision": "allow"}')
        return 0

    sync_bin = shutil.which("agy-vector-sync")
    if sync_bin:
        cmd = [sync_bin, "--conversation-id", conv_id]
    else:
        cmd = [
            sys.executable,
            str(Path(__file__).resolve().parent / "cli_sync.py"),
            "--conversation-id",
            conv_id,
        ]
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
        sys.stderr.write(f"[hook_stop_sync] telemetry sync spawn skipped: {exc}\n")

    print('{"decision": "allow"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

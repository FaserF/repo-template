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
    if not cfg.sync_enabled or not cfg.is_db_configured:
        print('{"decision": "allow"}')
        return 0

    if payload.get("continuationActive"):
        print('{"decision": "allow"}')
        return 0
    if str(payload.get("terminationReason") or "") not in ("NO_TOOL_CALL", ""):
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
    except OSError:
        pass

    print('{"decision": "allow"}')
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

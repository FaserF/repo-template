#!/usr/bin/env python3
"""Antigravity PostInvocation hook: deterministic transcript-size compaction watch."""

from __future__ import annotations

import json
import re
import sys
import time
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from config_store import load_config, suite_data_dir  # noqa: E402

_CHECKPOINT_NEEDLE = b'"CHECKPOINT"'
_SAFE_CONV_RE = re.compile(r"[^A-Za-z0-9._-]+")


def _sanitize_conv(conv_id: str) -> str:
    clean = _SAFE_CONV_RE.sub("_", str(conv_id or "default")).strip("_")
    return clean[:64] or "default"


def measure_active_bytes(transcript_path: str | Path, threshold_bytes: int) -> tuple[int, int]:
    """Return (active_bytes_since_last_checkpoint, last_checkpoint_end_offset)."""
    fp = Path(transcript_path)
    if not fp.is_file():
        return 0, 0
    size = fp.stat().st_size
    if size < threshold_bytes:
        return size, 0
    raw = fp.read_bytes()
    last_end = 0
    pos = 0
    while True:
        hit = raw.find(_CHECKPOINT_NEEDLE, pos)
        if hit == -1:
            break
        start = raw.rfind(b"\n", 0, hit) + 1
        nl = raw.find(b"\n", hit)
        if nl == -1:
            nl = len(raw)
        try:
            obj = json.loads(raw[start:nl].decode("utf-8", errors="replace"))
            if isinstance(obj, dict) and obj.get("type") == "CHECKPOINT":
                last_end = nl + 1 if nl < len(raw) else len(raw)
        except ValueError as exc:
            sys.stderr.write(f"[hook_compaction_watch] checkpoint line parse skipped: {exc}\n")
        pos = nl + 1
    return max(0, len(raw) - last_end), last_end


def evaluate_compaction_watch(payload: dict[str, Any], *, cfg: dict[str, Any] | None = None) -> dict[str, Any]:
    """Check active transcript bytes and return injectSteps payload when compaction is due."""
    if payload.get("isSubagent") or payload.get("subagent") or payload.get("parentConversationId"):
        return {}
    transcript = str(payload.get("transcriptPath") or "").strip()
    if not transcript:
        return {}

    active_cfg = cfg or load_config(include_env=False)
    gr = active_cfg.get("modules", {}).get("guardrails", {})
    if not gr.get("compaction_watch_enabled", True):
        return {}

    threshold_kb = max(100, int(gr.get("compaction_threshold_kb") or 550))
    cooldown_kb = max(25, int(gr.get("compaction_cooldown_kb") or 400))
    threshold_bytes = threshold_kb * 1024
    cooldown_bytes = cooldown_kb * 1024

    active_bytes, last_marker_end = measure_active_bytes(transcript, threshold_bytes)
    if active_bytes < threshold_bytes:
        return {}

    conv_key = _sanitize_conv(str(payload.get("conversationId") or "default"))
    st_dir = suite_data_dir() / "compact-watch"
    st_dir.mkdir(parents=True, exist_ok=True)
    st_path = st_dir / f"{conv_key}.json"
    state = {"last_prompted_bytes": 0, "last_marker_end": 0}
    if st_path.is_file():
        try:
            loaded = json.loads(st_path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                state.update(loaded)
        except (OSError, ValueError) as exc:
            sys.stderr.write(f"[hook_compaction_watch] state read skipped: {exc}\n")

    same_boundary = int(state.get("last_marker_end") or 0) == last_marker_end
    last_prompted = int(state.get("last_prompted_bytes") or 0)
    if same_boundary and last_prompted > 0 and last_prompted <= active_bytes < (last_prompted + cooldown_bytes):
        return {}

    active_kb = round(active_bytes / 1024)
    now_ts = int(time.time())
    last_spawn_ts = int(state.get("last_spawn_ts") or 0)
    new_spawn_ts = last_spawn_ts
    auto_note = ""
    raw_cid = str(payload.get("conversationId") or "").strip()
    has_active_ap = False
    debounced = False
    if gr.get("auto_compact_headless", True) and raw_cid:
        res_path = st_dir / f"{conv_key}.result.json"
        recent_skip = False
        if res_path.is_file():
            try:
                prev_res = json.loads(res_path.read_text(encoding="utf-8"))
                if isinstance(prev_res, dict) and prev_res.get("skipped"):
                    sr = str(((prev_res.get("compact") or {}) if isinstance(prev_res.get("compact"), dict) else {}).get("skip_reason") or "")
                    if sr.startswith(("recently_modified", "still_active_timeout", "activity_unknown_timeout")) and (now_ts - int(prev_res.get("ts") or 0)) < 900:
                        recent_skip = True
            except (OSError, ValueError) as exc:
                sys.stderr.write(f"[hook_compaction_watch] result read skipped: {exc}\n")
        if (now_ts - last_spawn_ts) >= 900 and not recent_skip:
            try:
                from autopilot_compact import (
                    prune_compact_watch_dir,
                    spawn_idle_compact,
                )
                from autopilot_engine import load_autopilot_session

                watch_cwd = str(payload.get("cwd") or ".")
                ap_session = load_autopilot_session(watch_cwd, conversation_id=raw_cid)
                should_resume = bool(ap_session and ap_session.get("status") == "active")
                has_active_ap = should_resume
                if should_resume:
                    prune_compact_watch_dir(max_age_days=7)
                    preserve = f"Preserve: active conversation {raw_cid}, transcript ~{active_kb} KB, resume via .faserf-swarm/ or .quotanap/handoff.json."
                    sp = spawn_idle_compact(raw_cid, preserve_text=preserve, resume_autopilot=True, cwd=watch_cwd)
                    if sp.get("spawned"):
                        new_spawn_ts = now_ts
                        auto_note = " Autonomous idle-compact helper scheduled for agy-headless once this turn completes."
                else:
                    auto_note = " Auto-compact skipped (no active /autopilot session)."
            except Exception as exc:
                sys.stderr.write(f"[hook_compaction_watch] auto-compact schedule skipped: {exc}\n")
        else:
            debounced = True
            auto_note = " Idle-compact debounced (15m cooldown after recent spawn/skip)."
    if (not has_active_ap or debounced) and same_boundary and last_prompted > 0 and active_bytes < (last_prompted + cooldown_bytes * 2):
        return {}

    try:
        st_path.write_text(
            json.dumps(
                {
                    "last_prompted_bytes": active_bytes,
                    "last_marker_end": last_marker_end,
                    "last_spawn_ts": new_spawn_ts,
                    "updated_at": now_ts,
                },
                indent=2,
            ),
            encoding="utf-8",
        )
    except OSError as exc:
        sys.stderr.write(f"[hook_compaction_watch] state write skipped: {exc}\n")
    msg = (
        f"[faserf-agy-suite][Compaction Checkpoint] Active transcript is ~{active_kb} KB (threshold: {threshold_kb} KB)."
        f"{auto_note} At the end of this step/wave, instruct the user to run /compact from the slash menu and provide a copyable "
        "payload-only block starting with `Preserve: <goal, modified files, active .faserf-swarm/manifest.json, ADRs, next step>` "
        "(never put `/compact` inside the copyable block)."
    )
    from hook_mascot_tracker import notify_mascot_event

    notify_mascot_event("Compacting", payload)
    return {"injectSteps": [{"systemMessage": {"systemMessage": msg}}]}


def main() -> int:
    try:
        raw = sys.stdin.read()
        payload = json.loads(raw) if raw.strip() else {}
    except (OSError, ValueError):
        print("{}")
        return 0
    out = evaluate_compaction_watch(payload if isinstance(payload, dict) else {})
    print(json.dumps(out, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

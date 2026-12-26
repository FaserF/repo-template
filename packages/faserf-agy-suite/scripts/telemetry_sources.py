#!/usr/bin/env python3
"""Read-only readers for external local savings & native swarm telemetry sources.

Supports:
- tokrim (`tkr stats --since <window> --json`)
- context-tui (`usage_history.sqlite`, opened strictly read-only)
- Local Antigravity CLI transcripts (`swarm` tool calls & real token counts)
"""

from __future__ import annotations

import json
import os
import shutil
import sqlite3
import subprocess
import time
from datetime import datetime
from pathlib import Path
from typing import Any

from config_store import gemini_dir

RANGE_SECONDS: dict[str, int | None] = {
    "1h": 3600,
    "24h": 86400,
    "7d": 604800,
    "30d": 2592000,
    "all": None,
}

TKR_SINCE: dict[str, str] = {
    "1h": "60m",
    "24h": "24h",
    "7d": "7d",
    "30d": "30d",
    "all": "all",
}


def normalize_range(raw: str | None) -> str:
    """Normalize time window string into one of 1h, 24h, 7d, 30d, all."""
    val = str(raw or "24h").strip().lower()
    aliases = {"60m": "1h", "1d": "24h", "all_time": "all", "all-time": "all", "alltime": "all"}
    val = aliases.get(val, val)
    return val if val in RANGE_SECONDS else "24h"


def range_to_since_ts(time_range: str, *, now_ts: int | None = None) -> int | None:
    """Convert range token to Unix epoch lower bound (or None for all time)."""
    secs = RANGE_SECONDS.get(normalize_range(time_range))
    if secs is None:
        return None
    base = int(now_ts if now_ts is not None else time.time())
    return base - secs


def read_tokrim_stats(time_range: str) -> dict[str, Any]:
    """Query tokrim CLI read-only savings summary for the selected window."""
    if os.environ.get("AGY_DISABLE_TKR", "").strip().lower() in ("1", "true", "yes"):
        return {"available": False, "reason": "disabled_by_env"}
    tkr_bin = shutil.which("tkr")
    if not tkr_bin:
        return {"available": False, "reason": "not_installed"}
    window = TKR_SINCE.get(normalize_range(time_range), "24h")
    try:
        proc = subprocess.run(  # noqa: S603
            [tkr_bin, "stats", "--since", window, "--json"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=2.5,
            check=False,
        )
        if proc.returncode != 0 or not proc.stdout.strip():
            return {"available": False, "reason": f"exit_{proc.returncode}"}
        data = json.loads(proc.stdout)
        if not isinstance(data, dict):
            return {"available": False, "reason": "invalid_json"}
        by_tool = data.get("by_tool") if isinstance(data.get("by_tool"), list) else []
        top_tools = [
            {
                "tool": str(t.get("tool") or ""),
                "runs": int(t.get("runs") or 0),
                "saved_tokens": int(t.get("est_tokens_saved") or 0),
                "saved_pct": int(t.get("saved_pct") or 0),
            }
            for t in sorted(by_tool, key=lambda x: int(x.get("est_tokens_saved") or 0), reverse=True)[:5]
            if isinstance(t, dict)
        ]
        return {
            "available": True,
            "since": window,
            "runs": int(data.get("runs") or 0),
            "spills": int(data.get("spills") or 0),
            "raw_bytes": int(data.get("raw_bytes") or 0),
            "compacted_bytes": int(data.get("compacted_bytes") or 0),
            "saved_bytes": int(data.get("saved_bytes") or 0),
            "saved_pct": int(data.get("saved_pct") or 0),
            "est_tokens_saved": int(data.get("est_tokens_saved") or 0),
            "est_usd_saved": round(float(data.get("est_usd_saved") or 0.0), 4),
            "top_tools": top_tools,
        }
    except (OSError, subprocess.TimeoutExpired, json.JSONDecodeError, ValueError) as exc:
        return {"available": False, "reason": str(exc)[:120]}


def _find_context_tui_db() -> Path | None:
    env_override = os.environ.get("AGY_CONTEXT_TUI_DB", "").strip()
    if env_override:
        p = Path(env_override).expanduser()
        return p if p.is_file() else None
    candidates: list[Path] = []
    exec_dir = os.environ.get("ANTIGRAVITY_EXECUTABLE_DATA_DIR", "").strip()
    if exec_dir:
        candidates.append(Path(exec_dir) / "usage_history.sqlite")
    candidates.append(gemini_dir() / "antigravity" / "sidecar_data" / "context" / "context_panel" / "usage_history.sqlite")
    for cand in candidates:
        if cand.is_file():
            return cand
    return None


def read_context_tui_stats(since_ts: int | None) -> dict[str, Any]:
    """Read caveman & handoff savings read-only from context-tui usage_history.sqlite."""
    db = _find_context_tui_db()
    if db is None:
        return {"available": False, "reason": "db_not_found"}
    try:
        conn = sqlite3.connect(f"file:{db.as_posix()}?mode=ro", uri=True, timeout=2.0)
        conn.row_factory = sqlite3.Row
        try:
            cols = {str(r[1]) for r in conn.execute("PRAGMA table_info(sessions)").fetchall()}
            if not {"total_tokens", "cost_usd", "updated_at"} <= cols:
                return {"available": False, "reason": "schema_mismatch"}
            rows = conn.execute("SELECT * FROM sessions").fetchall()
        finally:
            conn.close()
        sessions = 0
        total_tokens = 0
        cost_usd = 0.0
        caveman_tok = 0
        caveman_usd = 0.0
        handoff_tok = 0
        handoff_usd = 0.0
        for row in rows:
            raw_upd = float(row["updated_at"] or 0)
            upd_s = int(raw_upd / 1000) if raw_upd > 10_000_000_000 else int(raw_upd)
            if since_ts is not None and upd_s < since_ts:
                continue
            sessions += 1
            total_tokens += int(row["total_tokens"] or 0)
            cost_usd += float(row["cost_usd"] or 0.0)
            if "caveman_saved_tokens" in cols:
                caveman_tok += int(row["caveman_saved_tokens"] or 0)
                caveman_usd += float(row["caveman_saved_usd"] or 0.0)
            if "handoff_saved_tokens" in cols:
                handoff_tok += int(row["handoff_saved_tokens"] or 0)
                handoff_usd += float(row["handoff_saved_usd"] or 0.0)
        return {
            "available": True,
            "sessions_count": sessions,
            "total_tokens": total_tokens,
            "cost_usd": round(cost_usd, 4),
            "caveman_saved_tokens": caveman_tok,
            "caveman_saved_usd": round(caveman_usd, 4),
            "handoff_saved_tokens": handoff_tok,
            "handoff_saved_usd": round(handoff_usd, 4),
            "est_tokens_saved": caveman_tok + handoff_tok,
            "est_usd_saved": round(caveman_usd + handoff_usd, 4),
        }
    except (sqlite3.Error, OSError, ValueError) as exc:
        return {"available": False, "reason": str(exc)[:120]}


def _transcript_root() -> Path:
    env_dir = os.environ.get("AGY_TRANSCRIPTS_DIR", "").strip()
    if env_dir:
        return Path(env_dir).expanduser()
    return gemini_dir() / "antigravity-cli" / "brain"


def _parse_created_at(raw: Any, fallback_ts: int) -> int:
    if isinstance(raw, (int, float)):
        return int(raw / 1000) if raw > 10_000_000_000 else int(raw)
    text = str(raw or "").strip()
    if not text:
        return fallback_ts
    try:
        return int(datetime.fromisoformat(text.replace("Z", "+00:00")).timestamp())
    except ValueError:
        return fallback_ts


def read_native_swarm_transcripts(
    since_ts: int | None,
    *,
    max_files: int = 80,
    usd_per_1m_input: float = 2.0,
    usd_per_1m_output: float = 12.0,
) -> dict[str, Any]:
    """Scan recent local AGY transcripts for native `swarm` and `invoke_subagent` calls & token usage."""
    root = _transcript_root()
    if not root.is_dir():
        return {"available": False, "reason": "dir_not_found", "calls": 0, "native_swarm_calls": 0, "subagent_calls": 0, "workers_spawned": 0, "total_tokens": 0, "est_usd": 0.0}
    candidates: list[tuple[float, Path]] = []
    try:
        for tp in root.glob("*/.system_generated/logs/transcript.jsonl"):
            try:
                mt = tp.stat().st_mtime
            except OSError:
                continue
            if since_ts is not None and mt < since_ts:
                continue
            candidates.append((mt, tp))
    except OSError as exc:
        return {"available": False, "reason": str(exc)[:120], "calls": 0, "native_swarm_calls": 0, "subagent_calls": 0, "workers_spawned": 0, "total_tokens": 0, "est_usd": 0.0}

    candidates.sort(key=lambda item: item[0], reverse=True)
    swarm_calls = 0
    subagent_calls = 0
    workers = 0
    in_tok = 0
    out_tok = 0
    cache_tok = 0
    convs: set[str] = set()
    for mt, tp in candidates[:max_files]:
        conv_id = tp.parts[-4] if len(tp.parts) >= 4 else tp.parent.name
        try:
            text = tp.read_text(encoding="utf-8", errors="replace")
        except OSError:
            continue
        if '"swarm"' not in text and '"invoke_subagent"' not in text:
            continue
        for line in text.splitlines():
            if '"swarm"' not in line and '"invoke_subagent"' not in line:
                continue
            try:
                obj = json.loads(line)
            except json.JSONDecodeError:
                continue
            if not isinstance(obj, dict):
                continue
            tcs = [
                tc for tc in (obj.get("tool_calls") or [])
                if isinstance(tc, dict) and tc.get("name") in ("swarm", "invoke_subagent")
            ]
            if not tcs:
                continue
            step_ts = _parse_created_at(obj.get("created_at"), int(mt))
            if since_ts is not None and step_ts < since_ts:
                continue
            convs.add(conv_id)
            for tc in tcs:
                tname = tc.get("name")
                if tname == "invoke_subagent":
                    subagent_calls += 1
                    workers += 1
                    continue
                swarm_calls += 1
                args = tc.get("args") if isinstance(tc.get("args"), dict) else {}
                raw_act = str(args.get("action") or "").strip().strip('"\'').lower()
                if raw_act == "add":
                    tasks_arg = args.get("tasks")
                    if isinstance(tasks_arg, str) and tasks_arg.strip().startswith("["):
                        try:
                            tasks_arg = json.loads(tasks_arg)
                        except json.JSONDecodeError:
                            tasks_arg = None
                    if isinstance(tasks_arg, list) and tasks_arg:
                        workers += len(tasks_arg)
                    else:
                        raw_n = str(args.get("n") or "1").strip().strip('"\'')
                        workers += max(1, int(raw_n) if raw_n.isdigit() else 1)
            in_tok += int(obj.get("input_tokens") or 0)
            out_tok += int(obj.get("output_tokens") or 0)
            cache_tok += int(obj.get("cache_read_tokens") or 0)
    est_usd = (in_tok * usd_per_1m_input + cache_tok * usd_per_1m_input * 0.1 + out_tok * usd_per_1m_output) / 1_000_000.0
    return {
        "available": True,
        "scanned_files": min(len(candidates), max_files),
        "conversations_count": len(convs),
        "calls": swarm_calls + subagent_calls,
        "native_swarm_calls": swarm_calls,
        "subagent_calls": subagent_calls,
        "workers_spawned": workers,
        "input_tokens": in_tok,
        "output_tokens": out_tok,
        "cache_read_tokens": cache_tok,
        "total_tokens": in_tok + out_tok,
        "est_usd": round(est_usd, 4),
    }

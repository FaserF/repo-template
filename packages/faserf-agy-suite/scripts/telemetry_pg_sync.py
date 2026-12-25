#!/usr/bin/env python3
"""Optional best-effort PostgreSQL sync for redacted FaserF AGY Suite telemetry events."""

from __future__ import annotations

import sys
import time
from pathlib import Path
from typing import Any

SCRIPT_DIR = Path(__file__).resolve().parent
if str(SCRIPT_DIR) not in sys.path:
    sys.path.insert(0, str(SCRIPT_DIR))

from config_store import load_config  # noqa: E402
from telemetry_store import fetch_unsynced_events, mark_events_synced  # noqa: E402
from vector_client import _connect_pg  # noqa: E402
from vector_client import load_config as load_vec_config  # noqa: E402

_CREATE_TABLE_SQL = """
CREATE TABLE IF NOT EXISTS agy_suite_telemetry (
  event_key TEXT PRIMARY KEY,
  node_name TEXT NOT NULL DEFAULT 'unknown',
  ts BIGINT NOT NULL,
  category TEXT NOT NULL,
  action TEXT NOT NULL,
  backend TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT 'ok',
  problem_type TEXT NOT NULL DEFAULT '',
  mode TEXT NOT NULL DEFAULT '',
  ok BOOLEAN NOT NULL DEFAULT TRUE,
  attempts_count INTEGER NOT NULL DEFAULT 1,
  first_try_ok BOOLEAN NOT NULL DEFAULT TRUE,
  elapsed_ms INTEGER NOT NULL DEFAULT 0,
  wasted_ms INTEGER NOT NULL DEFAULT 0,
  input_tokens INTEGER NOT NULL DEFAULT 0,
  output_tokens INTEGER NOT NULL DEFAULT 0,
  saved_tokens INTEGER NOT NULL DEFAULT 0,
  saved_usd DOUBLE PRECISION NOT NULL DEFAULT 0.0,
  is_estimated BOOLEAN NOT NULL DEFAULT TRUE,
  error_msg TEXT NOT NULL DEFAULT ''
)
"""


def _safe_redact(text: str) -> str:
    if not text:
        return ""
    try:
        from suite_logger import redact

        return redact(str(text))[:320]
    except Exception:
        return str(text)[:320]


def _build_pg_row(ev: dict[str, Any], node_name: str) -> tuple[Any, ...]:
    """Build strictly redacted metric-only tuple (never includes prompts or local paths)."""
    return (
        str(ev.get("event_key") or ""),
        str(node_name or "unknown")[:64],
        int(ev.get("ts") or time.time()),
        str(ev.get("category") or "")[:32],
        str(ev.get("action") or "")[:48],
        str(ev.get("backend") or "")[:32],
        str(ev.get("status") or "ok")[:32],
        str(ev.get("problem_type") or "")[:32],
        str(ev.get("mode") or "")[:32],
        bool(ev.get("ok", True)),
        max(1, int(ev.get("attempts_count") or 1)),
        bool(ev.get("first_try_ok", True)),
        max(0, int(ev.get("elapsed_ms") or 0)),
        max(0, int(ev.get("wasted_ms") or 0)),
        max(0, int(ev.get("input_tokens") or 0)),
        max(0, int(ev.get("output_tokens") or 0)),
        max(0, int(ev.get("saved_tokens") or 0)),
        round(max(0.0, float(ev.get("saved_usd") or 0.0)), 6),
        bool(ev.get("is_estimated", True)),
        _safe_redact(str(ev.get("error_msg") or "")),
    )


def sync_to_postgres(*, batch_size: int = 200) -> dict[str, Any]:
    """Push unsynced redacted telemetry events to configured PostgreSQL vector DB."""
    cfg = load_config(include_env=False)
    tcfg = (cfg.get("modules") or {}).get("telemetry") or {}
    if tcfg.get("pg_sync", True) is False:
        return {"ok": True, "synced": 0, "pending": len(fetch_unsynced_events(limit=batch_size)), "reason": "pg_sync_disabled"}
    vcfg = load_vec_config()
    if not vcfg.is_db_configured:
        return {"ok": True, "synced": 0, "pending": len(fetch_unsynced_events(limit=batch_size)), "reason": "pg_not_configured"}
    rows = fetch_unsynced_events(limit=batch_size)
    if not rows:
        return {"ok": True, "synced": 0, "pending": 0, "reason": "up_to_date"}
    insert_sql = """
    INSERT INTO agy_suite_telemetry (
      event_key, node_name, ts, category, action, backend, status, problem_type, mode,
      ok, attempts_count, first_try_ok, elapsed_ms, wasted_ms,
      input_tokens, output_tokens, saved_tokens, saved_usd, is_estimated, error_msg
    ) VALUES (
      %s, %s, %s, %s, %s, %s, %s, %s, %s,
      %s, %s, %s, %s, %s,
      %s, %s, %s, %s, %s, %s
    )
    ON CONFLICT (event_key) DO NOTHING
    """
    node_name = _safe_redact(vcfg.node_name or "unknown")[:64]
    try:
        conn = _connect_pg(vcfg, connect_timeout=2)
        try:
            with conn.cursor() as cur:
                cur.execute(_CREATE_TABLE_SQL)
                for ev in rows:
                    cur.execute(insert_sql, _build_pg_row(ev, node_name))
            conn.commit()
        finally:
            conn.close()
        keys = [str(ev["event_key"]) for ev in rows if ev.get("event_key")]
        marked = mark_events_synced(keys)
        remaining = len(fetch_unsynced_events(limit=batch_size))
        return {"ok": True, "synced": marked, "pending": remaining, "reason": "synced"}
    except Exception as exc:
        return {"ok": False, "synced": 0, "pending": len(rows), "reason": "pg_sync_error", "error": _safe_redact(str(exc))}


if __name__ == "__main__":
    import json

    print(json.dumps(sync_to_postgres(), ensure_ascii=False))

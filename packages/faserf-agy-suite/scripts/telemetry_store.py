#!/usr/bin/env python3
"""Persistent SQLite (WAL) telemetry ledger for FaserF AGY Suite statistics & efficiency."""

from __future__ import annotations

import hashlib
import json
import os
import re
import sqlite3
import sys
import threading
import time
from datetime import datetime
from pathlib import Path
from typing import Any

from config_store import load_config, suite_data_dir

_SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS telemetry_events (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  event_key TEXT UNIQUE,
  ts INTEGER NOT NULL,
  category TEXT NOT NULL,
  action TEXT NOT NULL,
  backend TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT 'ok',
  problem_type TEXT NOT NULL DEFAULT '',
  mode TEXT NOT NULL DEFAULT '',
  repo TEXT NOT NULL DEFAULT '',
  task_id TEXT NOT NULL DEFAULT '',
  ok INTEGER NOT NULL DEFAULT 1,
  attempts_count INTEGER NOT NULL DEFAULT 1,
  first_try_ok INTEGER NOT NULL DEFAULT 1,
  elapsed_ms INTEGER NOT NULL DEFAULT 0,
  wasted_ms INTEGER NOT NULL DEFAULT 0,
  input_tokens INTEGER NOT NULL DEFAULT 0,
  output_tokens INTEGER NOT NULL DEFAULT 0,
  saved_tokens INTEGER NOT NULL DEFAULT 0,
  saved_usd REAL NOT NULL DEFAULT 0.0,
  is_estimated INTEGER NOT NULL DEFAULT 1,
  error_msg TEXT NOT NULL DEFAULT '',
  meta_json TEXT NOT NULL DEFAULT '{}',
  synced_pg INTEGER NOT NULL DEFAULT 0
);
CREATE TABLE IF NOT EXISTS telemetry_meta (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_tel_ts ON telemetry_events(ts);
CREATE INDEX IF NOT EXISTS idx_tel_cat_ts ON telemetry_events(category, ts);
CREATE INDEX IF NOT EXISTS idx_tel_backend_ts ON telemetry_events(backend, ts);
CREATE INDEX IF NOT EXISTS idx_tel_status_ts ON telemetry_events(status, ts);
CREATE INDEX IF NOT EXISTS idx_tel_synced ON telemetry_events(synced_pg);
"""

_EXTERNAL_BACKENDS = frozenset({"agx", "omniroute", "paseo", "hermes", "remote_a2a"})
_NATIVE_SWARM_OVERHEAD_TOKENS = 1800
_WRITE_LOCK = threading.Lock()
_LOG_FAIL_RE = re.compile(r"Subtask\s+'([^']+)'\s+failed\s+on\s+([a-z0-9_]+):\s*(.*)", re.S | re.I)


def db_path() -> Path:
    """Return path to local telemetry SQLite database."""
    return suite_data_dir() / "telemetry.db"


def _telemetry_cfg() -> dict[str, Any]:
    try:
        cfg = load_config(include_env=False)
        tcfg = (cfg.get("modules") or {}).get("telemetry")
        return tcfg if isinstance(tcfg, dict) else {}
    except (OSError, ValueError):
        return {}


def _rates() -> tuple[float, float]:
    tcfg = _telemetry_cfg()
    return float(tcfg.get("usd_per_1m_input", 2.0)), float(tcfg.get("usd_per_1m_output", 12.0))


def _estimate_usd(input_tokens: int, output_tokens: int) -> float:
    in_rate, out_rate = _rates()
    return round((max(0, input_tokens) * in_rate + max(0, output_tokens) * out_rate) / 1_000_000.0, 6)


def _redact(text: str, max_chars: int = 400) -> str:
    if not text:
        return ""
    try:
        from suite_logger import redact

        return redact(str(text))[:max_chars]
    except Exception:
        return str(text)[:max_chars]


def _redact_meta(value: Any) -> Any:
    if isinstance(value, str):
        return _redact(value, 240)
    if isinstance(value, dict):
        return {str(k)[:48]: _redact_meta(v) for k, v in list(value.items())[:24]}
    if isinstance(value, list):
        return [_redact_meta(v) for v in value[:12]]
    return value


def _normalize_repo(repo: str) -> str:
    raw = str(repo or "").strip()
    if not raw:
        return ""
    return _redact(Path(raw).name if ("/" in raw or "\\" in raw) else raw)[:80]


def _connect() -> sqlite3.Connection:
    p = db_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(p), timeout=5.0)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA journal_mode=WAL")
    conn.execute("PRAGMA busy_timeout=5000")
    conn.execute("PRAGMA synchronous=NORMAL")
    conn.executescript(_SCHEMA_SQL)
    return conn


def classify_problem(
    error_text: str,
    *,
    status: str = "",
    blocked: str = "",
    needs_local_fallback: bool = False,
) -> str:
    """Classify a swarm/backend failure into a canonical problem type."""
    st = status.strip().lower()
    blk = blocked.strip().lower()
    low = str(error_text or "").lower()
    if blk == "approval_required" or st == "approval_blocked":
        return "approval_blocked"
    if st == "circuit_open" or "circuit_open" in low:
        return "circuit_open"
    if st == "cooldown" or "cooldown" in low:
        return "cooldown"
    if st == "budget_exhausted" or "budget_exhausted" in low:
        return "budget_exhausted"
    if any(m in low for m in ("http 500", "http 502", "http 503", "http 504", "gateway timeout", "bad gateway")):
        return "http_5xx"
    if "timed out" in low or "timeout" in low or st == "timeout":
        return "timeout"
    if any(m in low for m in ("http 400", "http 401", "http 403", "http 404", "http 429", "unknown specialist")):
        return "http_4xx"
    if any(m in low for m in ("binary not found", "not configured", "not found", "profile_unknown", "unreachable", "connection refused", "terminated")):
        return "infra_missing"
    if any(m in low for m in ("quality guard", "empty content", "truncated", "rag dump")):
        return "quality_guard"
    if needs_local_fallback:
        return "local_fallback_leak"
    if st in ("failed", "error") or error_text:
        return "error"
    return ""


def _make_key(*parts: Any) -> str:
    return hashlib.sha256("|".join(str(p) for p in parts).encode("utf-8", errors="ignore")).hexdigest()[:24]


def _extract_usage(obj: dict[str, Any] | None) -> tuple[int, int, bool]:
    usage = obj.get("usage") if isinstance(obj, dict) and isinstance(obj.get("usage"), dict) else None
    if not usage:
        return 0, 0, False
    in_tok = int(usage.get("prompt_tokens") or usage.get("input_tokens") or 0)
    out_tok = int(usage.get("completion_tokens") or usage.get("output_tokens") or 0)
    return (in_tok, out_tok, True) if (in_tok > 0 or out_tok > 0) else (0, 0, False)


def record_event(
    *, category: str, action: str, backend: str = "", status: str = "ok", problem_type: str = "",
    mode: str = "", repo: str = "", task_id: str = "", ok: bool = True, attempts_count: int = 1,
    first_try_ok: bool = True, elapsed_ms: int = 0, wasted_ms: int = 0, input_tokens: int = 0,
    output_tokens: int = 0, saved_tokens: int = 0, saved_usd: float | None = None,
    is_estimated: bool = True, error_msg: str = "", meta: dict[str, Any] | None = None,
    ts: int | None = None, event_key: str | None = None,
) -> bool:
    """Persist a single redacted telemetry event. Never raises to callers."""
    if _telemetry_cfg().get("enabled", True) is False:
        return False
    ev_ts = int(ts if ts is not None else time.time())
    clean_err = _redact(error_msg)
    clean_repo = _normalize_repo(repo)
    prob = problem_type or (classify_problem(clean_err, status=status) if not ok else "")
    usd = float(saved_usd) if saved_usd is not None else _estimate_usd(saved_tokens, 0)
    meta_str = json.dumps(_redact_meta(meta), ensure_ascii=False)[:1200] if meta else "{}"
    if len(meta_str) >= 1200:
        meta_str = json.dumps({"truncated": True}, ensure_ascii=False)
    key = event_key or _make_key(category, action, backend, task_id, ev_ts, time.monotonic_ns(), os.getpid())
    try:
        with _WRITE_LOCK:
            conn = _connect()
            try:
                cur = conn.execute(
                    """INSERT OR IGNORE INTO telemetry_events (
                      event_key, ts, category, action, backend, status, problem_type, mode, repo, task_id,
                      ok, attempts_count, first_try_ok, elapsed_ms, wasted_ms,
                      input_tokens, output_tokens, saved_tokens, saved_usd, is_estimated, error_msg, meta_json, synced_pg
                    ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,0)""",
                    (
                        key, ev_ts, str(category)[:32], str(action)[:48], str(backend)[:32],
                        str(status)[:32], str(prob)[:32], str(mode)[:32], clean_repo, str(task_id)[:80],
                        1 if ok else 0, max(1, int(attempts_count)), 1 if first_try_ok else 0,
                        max(0, int(elapsed_ms)), max(0, int(wasted_ms)),
                        max(0, int(input_tokens)), max(0, int(output_tokens)),
                        max(0, int(saved_tokens)), round(max(0.0, usd), 6),
                        1 if is_estimated else 0, clean_err, meta_str,
                    ),
                )
                conn.commit()
                return cur.rowcount > 0
            finally:
                conn.close()
    except (sqlite3.Error, OSError) as exc:
        sys.stderr.write(f"[telemetry_store] record failed: {exc}\n")
        return False


def record_fswarm_run(summary: dict[str, Any], *, category: str = "fswarm") -> int:
    """Record one telemetry row per external result and native swarm task in a run summary."""
    if not isinstance(summary, dict) or _telemetry_cfg().get("enabled", True) is False:
        return 0
    ts = int(summary.get("ts") or time.time())
    mode = str(summary.get("mode") or "")
    repo = str(summary.get("repo") or "")
    recorded = 0
    for res in summary.get("results") or []:
        if not isinstance(res, dict):
            continue
        task_id = str(res.get("id") or "")
        ok = bool(res.get("ok"))
        blocked = str(res.get("blocked") or "")
        needs_local = bool(res.get("needs_local_fallback"))
        attempts = [a for a in (res.get("attempts") or []) if isinstance(a, dict)]
        backend = str(res.get("backend_used") or (attempts[-1].get("backend") if attempts else "") or "")
        elapsed_ms = max(0, int(res.get("elapsed_ms") or 0))
        failed_atts = [a for a in attempts if not a.get("ok")]
        wasted_ms = sum(max(0, int(a.get("elapsed_ms") or 0)) for a in failed_atts)
        if not ok and wasted_ms == 0:
            wasted_ms = elapsed_ms
        elif ok and failed_atts and wasted_ms == 0 and elapsed_ms > 0:
            wasted_ms = int(elapsed_ms * (len(failed_atts) / max(1, len(attempts))))
        last_err = next((str(a.get("error") or a.get("skipped") or "") for a in reversed(attempts) if not a.get("ok")), "")
        if not ok and not last_err:
            last_err = str(res.get("output") or "")
        skip_reason = str(attempts[-1].get("skipped") or "") if attempts and not ok else ""
        if blocked == "approval_required":
            status = "approval_blocked"
        elif ok:
            status = "ok"
        elif skip_reason in ("circuit_open", "cooldown", "budget_exhausted"):
            status = skip_reason
        elif needs_local:
            status = "fallback"
        elif "timed out" in last_err.lower() or "timeout" in last_err.lower():
            status = "timeout"
        else:
            status = "failed"
        prob = classify_problem(last_err, status=status, blocked=blocked, needs_local_fallback=needs_local)
        in_tok, out_tok, exact = _extract_usage(res)
        if not exact:
            prompt_chars = int(res.get("prompt_chars") or 0) or len(str(res.get("title") or "")) * 4
            out_chars = len(str(res.get("output") or ""))
            in_tok = max(1, prompt_chars // 4)
            out_tok = max(0, out_chars // 4)
        saved_tokens = 0
        saved_usd = 0.0
        if ok and backend in _EXTERNAL_BACKENDS:
            # Counterfactual: running the task as a native AGY swarm worker pays prompt+output+coordinator overhead.
            saved_tokens = in_tok + out_tok + _NATIVE_SWARM_OVERHEAD_TOKENS
            saved_usd = _estimate_usd(in_tok + _NATIVE_SWARM_OVERHEAD_TOKENS, out_tok)
        ek = _make_key(category, ts, mode, task_id, backend, status)
        out_str = str(res.get("output") or "")
        short_clean = ok and len(out_str.strip()) <= 64 and "no findings" in out_str.lower()
        if record_event(
            category=category, action="dispatch", backend=backend, status=status, problem_type=prob,
            mode=mode, repo=repo, task_id=task_id, ok=ok, attempts_count=max(1, len(attempts)),
            first_try_ok=ok and len(failed_atts) == 0, elapsed_ms=elapsed_ms, wasted_ms=wasted_ms,
            input_tokens=in_tok, output_tokens=out_tok, saved_tokens=saved_tokens, saved_usd=saved_usd,
            is_estimated=not exact, error_msg="" if ok else last_err,
            meta={"attempts": [{"b": a.get("backend"), "ok": a.get("ok"), "ms": a.get("elapsed_ms"), "sk": a.get("skipped")} for a in attempts[:6]], "short_clean": short_clean, "out_chars": len(out_str)},
            ts=ts, event_key=ek,
        ):
            recorded += 1
    for nt in summary.get("native_swarm_tasks") or []:
        if not isinstance(nt, dict):
            continue
        tid = str(nt.get("id") or "")
        prompt_chars = len(str(nt.get("prompt") or nt.get("title") or ""))
        ek = _make_key(category, ts, mode, tid, "native_swarm", "planned")
        if record_event(
            category=category, action="native_plan", backend="native_swarm", status="ok", mode=mode,
            repo=repo, task_id=tid, ok=True, attempts_count=1, first_try_ok=True,
            input_tokens=max(1, prompt_chars // 4), is_estimated=True, ts=ts, event_key=ek,
        ):
            recorded += 1
    return recorded


def _parse_iso_ts(raw: str) -> int:
    try:
        return int(datetime.fromisoformat(str(raw).replace("Z", "+00:00")).timestamp())
    except ValueError:
        return int(time.time())


def _is_backfilled() -> bool:
    try:
        conn = _connect()
        try:
            row = conn.execute("SELECT value FROM telemetry_meta WHERE key='legacy_backfill_v1'").fetchone()
            return bool(row and row["value"] == "1")
        finally:
            conn.close()
    except sqlite3.Error:
        return False


def backfill_from_legacy(*, force: bool = False) -> dict[str, int]:
    """Idempotently backfill historical events from fswarm_state.json and logs.jsonl."""
    if not force and _is_backfilled():
        return {"fswarm_events": 0, "log_events": 0, "skipped_bad_lines": 0}
    data_dir = suite_data_dir()
    fs_count = 0
    log_count = 0
    bad_lines = 0
    fs_path = data_dir / "fswarm_state.json"
    if fs_path.is_file():
        try:
            state = json.loads(fs_path.read_text(encoding="utf-8", errors="replace"))
            for run in state.get("runs") or []:
                if isinstance(run, dict):
                    fs_count += record_fswarm_run(run, category="fswarm")
        except (OSError, json.JSONDecodeError) as exc:
            sys.stderr.write(f"[telemetry_store] backfill fswarm_state skipped: {exc}\n")
    lg_path = data_dir / "logs.jsonl"
    if lg_path.is_file():
        try:
            for idx, line in enumerate(lg_path.read_text(encoding="utf-8", errors="replace").splitlines(), start=1):
                line = line.strip()
                if not line:
                    continue
                try:
                    rec = json.loads(line)
                except json.JSONDecodeError:
                    bad_lines += 1
                    continue
                if not isinstance(rec, dict):
                    continue
                src = str(rec.get("source") or "")
                if not src.startswith("fswarm."):
                    continue
                msg = str(rec.get("message") or "")
                ts = _parse_iso_ts(str(rec.get("ts") or ""))
                backend = src.split(".", 1)[1].strip().lower()
                m = _LOG_FAIL_RE.search(msg)
                task_id = m.group(1) if m else ""
                err_txt = m.group(3) if m else msg
                if err_txt.strip().lower() in ("boom",):
                    continue
                prob = classify_problem(err_txt, status="failed")
                ek = _make_key("legacy_log", idx, ts, backend, task_id, msg[:80])
                if record_event(
                    category="fswarm", action="legacy_log_error", backend=backend,
                    status="timeout" if prob == "timeout" else ("circuit_open" if "circuit breaker" in msg.lower() else "failed"),
                    problem_type="circuit_open" if "circuit breaker" in msg.lower() else prob,
                    task_id=task_id, ok=False, attempts_count=1, first_try_ok=False,
                    error_msg=err_txt, ts=ts, event_key=ek,
                ):
                    log_count += 1
        except OSError as exc:
            sys.stderr.write(f"[telemetry_store] backfill logs.jsonl skipped: {exc}\n")
    try:
        with _WRITE_LOCK:
            conn = _connect()
            try:
                conn.execute("INSERT OR REPLACE INTO telemetry_meta(key, value) VALUES('legacy_backfill_v1', '1')")
                conn.commit()
            finally:
                conn.close()
    except sqlite3.Error as exc:
        sys.stderr.write(f"[telemetry_store] mark backfill failed: {exc}\n")
    return {"fswarm_events": fs_count, "log_events": log_count, "skipped_bad_lines": bad_lines}


def query_events(
    *, since_ts: int | None = None, category: str = "", backend: str = "", status: str = "",
    problem_type: str = "", repo: str = "", mode: str = "", limit: int = 5000,
) -> list[dict[str, Any]]:
    """Query telemetry events with optional time window and multi-dimension filters."""
    clauses: list[str] = []
    params: list[Any] = []
    if since_ts is not None:
        clauses.append("ts >= ?")
        params.append(int(since_ts))
    for col, val in (("category", category), ("backend", backend), ("status", status), ("problem_type", problem_type), ("mode", mode)):
        clean = str(val or "").strip()
        if clean:
            clauses.append(f"{col} = ?")
            params.append(clean)
    if repo.strip():
        clauses.append("LOWER(repo) LIKE ?")
        params.append(f"%{repo.strip().lower()}%")
    where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
    sql = f"SELECT * FROM telemetry_events {where} ORDER BY ts DESC, id DESC LIMIT ?"
    params.append(max(1, min(int(limit), 20000)))
    try:
        conn = _connect()
        try:
            return [dict(r) for r in conn.execute(sql, params).fetchall()]
        finally:
            conn.close()
    except sqlite3.Error:
        return []


def list_distinct_filters() -> dict[str, list[str]]:
    """Return available filter values currently stored in telemetry_events."""
    out: dict[str, list[str]] = {"categories": [], "backends": [], "statuses": [], "problem_types": [], "repos": [], "modes": []}
    mapping = {"categories": "category", "backends": "backend", "statuses": "status", "problem_types": "problem_type", "repos": "repo", "modes": "mode"}
    try:
        conn = _connect()
        try:
            for k, col in mapping.items():
                rows = conn.execute(f"SELECT DISTINCT {col} AS v FROM telemetry_events WHERE {col} != '' ORDER BY {col}").fetchall()
                out[k] = [str(r["v"]) for r in rows]
        finally:
            conn.close()
    except sqlite3.Error:
        return out
    return out


def fetch_unsynced_events(*, limit: int = 200) -> list[dict[str, Any]]:
    try:
        conn = _connect()
        try:
            rows = conn.execute("SELECT * FROM telemetry_events WHERE synced_pg = 0 ORDER BY ts ASC, id ASC LIMIT ?", (max(1, min(limit, 500)),)).fetchall()
            return [dict(r) for r in rows]
        finally:
            conn.close()
    except sqlite3.Error:
        return []


def mark_events_synced(event_keys: list[str]) -> int:
    if not event_keys:
        return 0
    try:
        with _WRITE_LOCK:
            conn = _connect()
            try:
                placeholders = ",".join("?" for _ in event_keys)
                cur = conn.execute(f"UPDATE telemetry_events SET synced_pg = 1 WHERE event_key IN ({placeholders})", event_keys)
                conn.commit()
                return cur.rowcount
            finally:
                conn.close()
    except sqlite3.Error:
        return 0


def reset_telemetry(*, mark_backfilled: bool = False) -> dict[str, Any]:
    """Delete all stored telemetry events; optionally skip legacy re-backfill."""
    with _WRITE_LOCK:
        conn = _connect()
        try:
            cnt = int(conn.execute("SELECT COUNT(*) FROM telemetry_events").fetchone()[0])
            conn.execute("DELETE FROM telemetry_events")
            conn.execute("DELETE FROM telemetry_meta")
            if mark_backfilled:
                conn.execute("INSERT OR REPLACE INTO telemetry_meta(key, value) VALUES('legacy_backfill_v1', '1')")
            conn.commit()
            return {"ok": True, "deleted": cnt, "marked_backfilled": mark_backfilled}
        finally:
            conn.close()


def prune_old_events(retention_days: int = 365) -> int:
    cutoff = int(time.time()) - max(7, int(retention_days)) * 86400
    try:
        with _WRITE_LOCK:
            conn = _connect()
            try:
                cur = conn.execute("DELETE FROM telemetry_events WHERE ts < ?", (cutoff,))
                conn.commit()
                return cur.rowcount
            finally:
                conn.close()
    except sqlite3.Error:
        return 0

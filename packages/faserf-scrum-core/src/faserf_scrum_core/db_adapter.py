"""Unified multi-DB adapter (SQLite / MariaDB / Postgres) with local SQLite cache and offline outbox."""

from __future__ import annotations

import json
import logging
import os
import sqlite3
import time
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

logger = logging.getLogger("faserf_scrum_core.db_adapter")

psycopg: Any = None
psycopg_dict_row: Any = None
try:
    import psycopg as _psycopg
    from psycopg.rows import dict_row as _dict_row

    psycopg = _psycopg
    psycopg_dict_row = _dict_row
except ImportError:  # pragma: no cover - optional dependency
    psycopg = None
    psycopg_dict_row = None

__all__ = [
    "enqueue_outbox",
    "init_outbox_schema",
    "init_postgres_schema",
    "open_postgres_connection",
    "pending_outbox_count",
    "psycopg",
    "redact_dsn",
    "replay_outbox",
    "resolve_pg_dsn",
    "sqlite_def_to_pg",
    "write_task_outbox_fallback",
]


def write_task_outbox_fallback(sqlite_path: Path, op: str, tid: str, row: dict[str, Any] | None = None) -> None:
    """Mirror a task upsert/delete to local SQLite cache and enqueue for remote replay."""
    from .schema import init_sqlite_schema

    init_sqlite_schema(sqlite_path)
    enqueue_outbox(sqlite_path, op, "scrum_tasks", "task_id", tid, row)
    conn = sqlite3.connect(str(sqlite_path), timeout=15.0)
    try:
        if op == "delete":
            conn.execute("DELETE FROM scrum_subtasks WHERE task_id = ?", (tid,))
            conn.execute("DELETE FROM scrum_comments WHERE task_id = ?", (tid,))
            conn.execute("DELETE FROM scrum_tasks WHERE task_id = ?", (tid,))
        elif row:
            cols = list(row.keys())
            ph = ",".join("?" * len(cols))
            upd = ", ".join(f"{c} = excluded.{c}" for c in cols if c != "task_id")
            conn.execute(
                f"INSERT INTO scrum_tasks ({', '.join(cols)}) VALUES ({ph}) ON CONFLICT(task_id) DO UPDATE SET {upd}",
                tuple(row[c] for c in cols),
            )
        conn.commit()
    finally:
        conn.close()


def resolve_pg_dsn(explicit_dsn: str | None = None) -> str:
    """Resolve Postgres DSN from explicit argument or standard environment variables."""
    if explicit_dsn and explicit_dsn.strip():
        return explicit_dsn.strip()
    mode = (os.environ.get("AGY_DB_BACKEND") or os.environ.get("SCRUM_DB_BACKEND") or "auto").strip().lower()
    if mode in ("sqlite", "mariadb"):
        return ""
    for key in ("SCRUM_PG_DSN", "SCRUM_DATABASE_URL", "DATABASE_URL"):
        val = os.environ.get(key, "").strip()
        if val.startswith(("postgres://", "postgresql://")):
            return val
    return ""


def redact_dsn(dsn: str) -> dict[str, Any]:
    """Extract safe host/port/database metadata from a Postgres DSN (never returns password)."""
    if not dsn:
        return {}
    try:
        parsed = urlparse(dsn)
        return {
            "host": parsed.hostname or "",
            "port": parsed.port or 5432,
            "database": (parsed.path or "").lstrip("/") or "postgres",
        }
    except ValueError:
        return {"host": "", "port": 5432, "database": ""}


def sqlite_def_to_pg(sqlite_def: str) -> str:
    """Convert a simple SQLite column definition string into PostgreSQL DDL."""
    out = sqlite_def.replace("REAL", "DOUBLE PRECISION").replace("INTEGER", "INTEGER")
    return out


@contextmanager
def open_postgres_connection(pg_dsn: str, *, connect_timeout: int = 8) -> Iterator[Any]:
    """Open a transactional psycopg v3 connection returning dict rows."""
    if psycopg is None:
        raise RuntimeError("psycopg is not installed; install faserf-scrum-core[postgres]")
    conn = psycopg.connect(pg_dsn, row_factory=psycopg_dict_row, connect_timeout=connect_timeout)
    try:
        with conn.cursor() as cur:
            yield cur
        conn.commit()
    except Exception:
        conn.rollback()
        raise
    finally:
        conn.close()


def init_postgres_schema(
    pg_dsn: str,
    extra_columns: tuple[tuple[str, str, str], ...],
) -> None:
    """Idempotently create Scrum tables, counters, columns, and indexes in PostgreSQL."""
    with open_postgres_connection(pg_dsn) as cur:
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_tasks (
                task_id VARCHAR(64) PRIMARY KEY,
                title TEXT NOT NULL,
                repo_path TEXT NOT NULL DEFAULT '',
                prompt TEXT NOT NULL,
                raw_prompt TEXT NOT NULL,
                priority VARCHAR(8) NOT NULL DEFAULT 'P2',
                status VARCHAR(32) NOT NULL DEFAULT 'backlog',
                model VARCHAR(128) NOT NULL DEFAULT 'hydrogen',
                thinking_level VARCHAR(32) NOT NULL DEFAULT 'medium',
                schedule_at DOUBLE PRECISION,
                cron_expr VARCHAR(64) NOT NULL DEFAULT '',
                session_id VARCHAR(128),
                thread_id VARCHAR(128),
                prefilter_mode VARCHAR(32) NOT NULL DEFAULT 'auto',
                error_summary TEXT NOT NULL DEFAULT '',
                resume_after DOUBLE PRECISION,
                created_at DOUBLE PRECISION NOT NULL,
                updated_at DOUBLE PRECISION NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_subtasks (
                subtask_id VARCHAR(64) PRIMARY KEY,
                task_id VARCHAR(64) NOT NULL,
                prompt TEXT NOT NULL,
                status VARCHAR(32) NOT NULL DEFAULT 'pending',
                acp_queue_id VARCHAR(128),
                created_at DOUBLE PRECISION NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_settings (
                setting_key VARCHAR(128) PRIMARY KEY,
                value_json TEXT NOT NULL,
                updated_at DOUBLE PRECISION NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_comments (
                comment_id VARCHAR(64) PRIMARY KEY,
                task_id VARCHAR(64) NOT NULL,
                author VARCHAR(128) NOT NULL DEFAULT 'agent',
                visibility VARCHAR(16) NOT NULL DEFAULT 'internal',
                kind VARCHAR(32) NOT NULL DEFAULT 'note',
                body TEXT NOT NULL,
                github_comment_id VARCHAR(128) NOT NULL DEFAULT '',
                synced_at DOUBLE PRECISION,
                created_at DOUBLE PRECISION NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_prefix_counters (
                prefix VARCHAR(32) PRIMARY KEY,
                next_seq INTEGER NOT NULL DEFAULT 1
            )
            """
        )
        for col_name, sqlite_def, _mariadb_def in extra_columns:
            pg_def = sqlite_def_to_pg(sqlite_def)
            cur.execute(f"ALTER TABLE scrum_tasks ADD COLUMN IF NOT EXISTS {col_name} {pg_def}")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_status_prio ON scrum_tasks(status, priority, created_at)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_issue_key ON scrum_tasks(issue_key)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_fingerprint ON scrum_tasks(fingerprint)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_subtasks_task ON scrum_subtasks(task_id, created_at)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_comments_task ON scrum_comments(task_id, created_at)")


def init_outbox_schema(sqlite_path: Path) -> None:
    """Create the local persistent offline sync outbox table in SQLite."""
    sqlite_path.parent.mkdir(parents=True, exist_ok=True)
    conn = sqlite3.connect(str(sqlite_path), timeout=15.0)
    try:
        conn.execute("PRAGMA journal_mode=WAL")
        conn.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_sync_outbox (
                outbox_id INTEGER PRIMARY KEY AUTOINCREMENT,
                op TEXT NOT NULL,
                table_name TEXT NOT NULL,
                pk_col TEXT NOT NULL,
                pk_val TEXT NOT NULL,
                payload_json TEXT NOT NULL,
                attempts INTEGER NOT NULL DEFAULT 0,
                last_error TEXT NOT NULL DEFAULT '',
                created_at REAL NOT NULL,
                next_retry_at REAL NOT NULL DEFAULT 0
            )
            """
        )
        conn.execute(
            "CREATE UNIQUE INDEX IF NOT EXISTS idx_outbox_entity ON scrum_sync_outbox(table_name, pk_col, pk_val)"
        )
        conn.commit()
    finally:
        conn.close()


def enqueue_outbox(
    sqlite_path: Path,
    op: str,
    table_name: str,
    pk_col: str,
    pk_val: str,
    payload: dict[str, Any] | None = None,
) -> None:
    """Idempotently enqueue/coalesce an offline write op in the local SQLite outbox."""
    init_outbox_schema(sqlite_path)
    now = time.time()
    body = json.dumps(payload or {}, ensure_ascii=False, default=str)
    conn = sqlite3.connect(str(sqlite_path), timeout=15.0)
    try:
        conn.execute(
            """
            INSERT INTO scrum_sync_outbox (op, table_name, pk_col, pk_val, payload_json, attempts, last_error, created_at, next_retry_at)
            VALUES (?, ?, ?, ?, ?, 0, '', ?, 0)
            ON CONFLICT(table_name, pk_col, pk_val) DO UPDATE SET
                op = excluded.op,
                payload_json = excluded.payload_json,
                last_error = '',
                next_retry_at = 0
            """,
            (op, table_name, pk_col, pk_val, body, now),
        )
        conn.commit()
    finally:
        conn.close()


def pending_outbox_count(sqlite_path: Path) -> int:
    """Return count of queued offline outbox mutations."""
    if not sqlite_path.exists():
        return 0
    conn = sqlite3.connect(str(sqlite_path), timeout=10.0)
    try:
        cur = conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table' AND name='scrum_sync_outbox'"
        )
        if cur.fetchone() is None:
            return 0
        row = conn.execute("SELECT COUNT(*) FROM scrum_sync_outbox").fetchone()
        return int(row[0]) if row else 0
    finally:
        conn.close()


def _apply_outbox_item(cur: Any, backend: str, row: sqlite3.Row) -> None:
    op = str(row["op"])
    table = str(row["table_name"])
    pk_col = str(row["pk_col"])
    pk_val = str(row["pk_val"])
    if table not in ("scrum_tasks", "scrum_subtasks", "scrum_comments", "scrum_settings"):
        raise ValueError(f"disallowed outbox table: {table}")
    if op == "delete":
        cur.execute(f"DELETE FROM {table} WHERE {pk_col} = %s", (pk_val,))
        return
    payload = json.loads(str(row["payload_json"] or "{}"))
    if not isinstance(payload, dict) or not payload:
        return
    cols = list(payload.keys())
    vals = [payload[c] for c in cols]
    placeholders = ", ".join(["%s"] * len(cols))
    if backend == "postgres":
        updates = ", ".join(f"{c} = EXCLUDED.{c}" for c in cols if c != pk_col)
        sql = f"INSERT INTO {table} ({', '.join(cols)}) VALUES ({placeholders}) ON CONFLICT ({pk_col}) DO UPDATE SET {updates}"
    else:
        updates = ", ".join(f"{c} = VALUES({c})" for c in cols if c != pk_col)
        sql = f"INSERT INTO {table} ({', '.join(cols)}) VALUES ({placeholders}) ON DUPLICATE KEY UPDATE {updates}"
    cur.execute(sql, tuple(vals))


def replay_outbox(
    sqlite_path: Path,
    backend: str,
    *,
    pg_dsn: str | None = None,
    mariadb_config: dict[str, Any] | None = None,
    max_batch: int = 50,
    ignore_backoff: bool = False,
) -> dict[str, Any]:
    """Replay queued SQLite outbox rows idempotently to Postgres or MariaDB."""
    if backend not in ("postgres", "mariadb") or not sqlite_path.exists():
        return {"replayed": 0, "remaining": pending_outbox_count(sqlite_path), "errors": []}
    init_outbox_schema(sqlite_path)
    now = time.time()
    conn = sqlite3.connect(str(sqlite_path), timeout=15.0)
    conn.row_factory = sqlite3.Row
    try:
        if ignore_backoff:
            rows = conn.execute("SELECT * FROM scrum_sync_outbox ORDER BY outbox_id ASC LIMIT ?", (max_batch,)).fetchall()
        else:
            rows = conn.execute(
                "SELECT * FROM scrum_sync_outbox WHERE next_retry_at <= ? ORDER BY outbox_id ASC LIMIT ?",
                (now, max_batch),
            ).fetchall()
    finally:
        conn.close()
    if not rows:
        return {"replayed": 0, "remaining": pending_outbox_count(sqlite_path), "errors": []}

    replayed = 0
    errors: list[str] = []
    for row in rows:
        oid = int(row["outbox_id"])
        attempts = int(row["attempts"] or 0) + 1
        try:
            if backend == "postgres":
                assert pg_dsn
                with open_postgres_connection(pg_dsn) as cur:
                    _apply_outbox_item(cur, "postgres", row)
            else:
                from .schema import open_db_connection

                with open_db_connection("mariadb", sqlite_path, mariadb_config) as cur:
                    _apply_outbox_item(cur._cursor, "mariadb", row)  # noqa: SLF001
            sq = sqlite3.connect(str(sqlite_path), timeout=15.0)
            try:
                sq.execute("DELETE FROM scrum_sync_outbox WHERE outbox_id = ?", (oid,))
                sq.commit()
            finally:
                sq.close()
            replayed += 1
        except Exception as exc:  # noqa: BLE001
            msg = str(exc)[:240]
            errors.append(msg)
            backoff = min(300.0, float(2 ** min(attempts, 8)))
            sq = sqlite3.connect(str(sqlite_path), timeout=15.0)
            try:
                sq.execute(
                    "UPDATE scrum_sync_outbox SET attempts = ?, last_error = ?, next_retry_at = ? WHERE outbox_id = ?",
                    (attempts, msg, now + backoff, oid),
                )
                sq.commit()
            finally:
                sq.close()
            break
    return {"replayed": replayed, "remaining": pending_outbox_count(sqlite_path), "errors": errors}

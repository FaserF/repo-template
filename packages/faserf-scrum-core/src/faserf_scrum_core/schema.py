"""Unified SQLite/MariaDB schema definitions and idempotent migrations for Scrum."""

from __future__ import annotations

import logging
import sqlite3
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Any

from .keys import DEFAULT_REPO_PREFIXES

logger = logging.getLogger("faserf_scrum_core.schema")

__all__ = [
    "DEFAULT_SCRUM_SETTINGS",
    "EXTRA_COLUMNS",
    "INTERNAL_ISSUE_SOURCES",
    "PRIORITY_ORDER",
    "VALID_STATUSES",
    "DBCursorWrapper",
    "init_mariadb_schema",
    "init_sqlite_schema",
    "is_internal_only_task",
    "open_db_connection",
]

pymysql: Any = None
try:
    import pymysql as _pymysql
    import pymysql.cursors

    pymysql = _pymysql
except ImportError:  # pragma: no cover - optional dependency
    pymysql = None

PRIORITY_ORDER: dict[str, int] = {"P0": 0, "P1": 1, "P2": 2, "P3": 3}

VALID_STATUSES: tuple[str, ...] = (
    "idea",
    "triage",
    "backlog",
    "planned",
    "queued",
    "running",
    "paused_quota",
    "in_review",
    "awaiting_release",
    "done",
    "failed",
)

INTERNAL_ISSUE_SOURCES: frozenset[str] = frozenset(
    {"internal_issue", "issue_reporter", "scrum_issue"}
)

DEFAULT_SCRUM_SETTINGS: dict[str, Any] = {
    "default_model": "hydrogen",
    "default_thinking": "medium",
    "omnifilter_enabled": True,
    "omnifilter_model": "auto/smart",
    "omnifilter_mode": "auto_apply",
    "auto_dispatch_enabled": True,
    "auto_quota_recovery": True,
    "workspace_roots": ["/workspaces"],
    "custom_repos": [],
    "github_projects_enabled": False,
    "github_projects_owner": "",
    "github_projects_number": 0,
    "github_projects_title": "FaserF Fleet Scrum",
    "github_projects_auto_create": True,
    "github_projects_sync_interval_s": 300,
    "github_projects_token": "",
    "quotanap_gate_enabled": True,
    "fleet_routing_enabled": True,
    "auto_intake_github_enabled": False,
    "auto_intake_ci_enabled": False,
    "auto_intake_auto_run": False,
    "auto_intake_labels": ["ai:ready", "bug"],
    "default_autonomy_mode": "branch_pr",
    "paseo_routing_enabled": True,
    "paseo_url": "",
    "paseo_api_key": "",
    "paseo_escalate_on_failure": True,
    "repo_prefixes": dict(DEFAULT_REPO_PREFIXES),
    "cevlon_scrum_url": "",
    "cevlon_scrum_token": "",
    "default_issue_target": "github",
}

EXTRA_COLUMNS: tuple[tuple[str, str, str], ...] = (
    ("repo_full_name", "TEXT NOT NULL DEFAULT ''", "VARCHAR(255) NOT NULL DEFAULT ''"),
    ("target_node", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("source", "TEXT NOT NULL DEFAULT 'manual'", "VARCHAR(32) NOT NULL DEFAULT 'manual'"),
    ("skill_preset", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("autonomy_mode", "TEXT NOT NULL DEFAULT 'branch_pr'", "VARCHAR(32) NOT NULL DEFAULT 'branch_pr'"),
    ("branch_name", "TEXT NOT NULL DEFAULT ''", "VARCHAR(255) NOT NULL DEFAULT ''"),
    ("pr_url", "TEXT NOT NULL DEFAULT ''", "VARCHAR(512) NOT NULL DEFAULT ''"),
    ("pr_number", "INTEGER", "INT NULL"),
    ("issue_number", "INTEGER", "INT NULL"),
    ("issue_url", "TEXT NOT NULL DEFAULT ''", "VARCHAR(512) NOT NULL DEFAULT ''"),
    ("github_project_item_id", "TEXT NOT NULL DEFAULT ''", "VARCHAR(128) NOT NULL DEFAULT ''"),
    ("github_project_number", "INTEGER", "INT NULL"),
    ("github_synced_at", "REAL", "DOUBLE NULL"),
    ("claimed_by", "TEXT NOT NULL DEFAULT ''", "VARCHAR(128) NOT NULL DEFAULT ''"),
    ("progress_summary", "TEXT NOT NULL DEFAULT ''", "TEXT NOT NULL"),
    ("last_heartbeat_at", "REAL", "DOUBLE NULL"),
    ("dedup_key", "TEXT NOT NULL DEFAULT ''", "VARCHAR(255) NOT NULL DEFAULT ''"),
    ("executor", "TEXT NOT NULL DEFAULT 'auto'", "VARCHAR(32) NOT NULL DEFAULT 'auto'"),
    ("resolved_executor", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("escalated_from_paseo", "INTEGER NOT NULL DEFAULT 0", "TINYINT(1) NOT NULL DEFAULT 0"),
    ("paseo_session_id", "TEXT NOT NULL DEFAULT ''", "VARCHAR(128) NOT NULL DEFAULT ''"),
    ("paseo_provider", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("paseo_mode", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("paseo_attempts", "INTEGER NOT NULL DEFAULT 0", "INT NOT NULL DEFAULT 0"),
    ("worktree_path", "TEXT NOT NULL DEFAULT ''", "VARCHAR(512) NOT NULL DEFAULT ''"),
    ("sandbox_status", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("sandbox_url", "TEXT NOT NULL DEFAULT ''", "VARCHAR(512) NOT NULL DEFAULT ''"),
    ("sandbox_evidence_json", "TEXT NOT NULL DEFAULT '{}'", "MEDIUMTEXT NOT NULL"),
    ("idea_tags_json", "TEXT NOT NULL DEFAULT '[]'", "TEXT NOT NULL"),
    # Internal issue reporting & version lifecycle columns
    ("issue_key", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("kind", "TEXT NOT NULL DEFAULT 'task'", "VARCHAR(32) NOT NULL DEFAULT 'task'"),
    ("severity", "TEXT NOT NULL DEFAULT 'info'", "VARCHAR(24) NOT NULL DEFAULT 'info'"),
    ("labels_json", "TEXT NOT NULL DEFAULT '[]'", "TEXT NOT NULL"),
    ("fingerprint", "TEXT NOT NULL DEFAULT ''", "VARCHAR(128) NOT NULL DEFAULT ''"),
    ("internal_only", "INTEGER NOT NULL DEFAULT 0", "TINYINT(1) NOT NULL DEFAULT 0"),
    ("reported_version", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("reported_channel", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("affected_versions_json", "TEXT NOT NULL DEFAULT '[]'", "TEXT NOT NULL"),
    ("occurrence_count", "INTEGER NOT NULL DEFAULT 1", "INT NOT NULL DEFAULT 1"),
    ("source_app", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("environment_json", "TEXT NOT NULL DEFAULT '{}'", "TEXT NOT NULL"),
    ("fixed_in_commit", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("commits_json", "TEXT NOT NULL DEFAULT '[]'", "MEDIUMTEXT NOT NULL"),
    ("fixed_in_version", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("fixed_channel", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("fixed_in_dev_version", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("fixed_in_beta_version", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("fixed_in_rc_version", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("fixed_in_stable_version", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
    ("release_url", "TEXT NOT NULL DEFAULT ''", "VARCHAR(512) NOT NULL DEFAULT ''"),
    ("assignee", "TEXT NOT NULL DEFAULT ''", "VARCHAR(128) NOT NULL DEFAULT ''"),
    # Autopilot proposal / epic specification columns
    ("complexity_tier", "TEXT NOT NULL DEFAULT ''", "VARCHAR(32) NOT NULL DEFAULT ''"),
    ("sanity_score", "REAL", "DOUBLE NULL"),
    ("design_spec_md", "TEXT NOT NULL DEFAULT ''", "MEDIUMTEXT NOT NULL"),
    ("autopilot_session_id", "TEXT NOT NULL DEFAULT ''", "VARCHAR(64) NOT NULL DEFAULT ''"),
)


def is_internal_only_task(task: dict[str, Any]) -> bool:
    """Return True when a Scrum card must NEVER be pushed to public GitHub Issues/Projects."""
    if bool(task.get("internal_only")):
        return True
    src = str(task.get("source") or "").strip().lower()
    has_gh_issue = task.get("issue_number") not in (None, "", 0)
    return src in INTERNAL_ISSUE_SOURCES and not has_gh_issue


def _translate_placeholders_mariadb(sql: str) -> str:
    """Replace unquoted `?` placeholders with `%s` while preserving literal `?` and `%`."""
    out: list[str] = []
    in_single = False
    i = 0
    n = len(sql)
    while i < n:
        ch = sql[i]
        if ch == "'":
            out.append(ch)
            if in_single and i + 1 < n and sql[i + 1] == "'":
                out.append("'")
                i += 2
                continue
            in_single = not in_single
        elif ch == "?" and not in_single:
            out.append("%s")
        elif ch == "%":
            out.append("%%")
        else:
            out.append(ch)
        i += 1
    return "".join(out)


class DBCursorWrapper:
    """Normalizes `?` vs `%s` placeholders and dict row returns across SQLite and MariaDB."""

    def __init__(self, backend: str, cursor: Any) -> None:
        self._backend = backend
        self._cursor = cursor

    def execute(self, sql: str, params: tuple[Any, ...] | list[Any] = ()) -> Any:
        q = _translate_placeholders_mariadb(sql) if self._backend in ("mariadb", "postgres") else sql
        self._cursor.execute(q, tuple(params))
        return self._cursor

    def fetchone(self) -> dict[str, Any] | None:
        row = self._cursor.fetchone()
        return dict(row) if row is not None else None

    def fetchall(self) -> list[dict[str, Any]]:
        return [dict(r) for r in self._cursor.fetchall()]

    @property
    def rowcount(self) -> int:
        return int(getattr(self._cursor, "rowcount", 0))


@contextmanager
def open_db_connection(
    backend: str,
    sqlite_path: Path,
    mariadb_config: dict[str, Any] | None,
    *,
    pg_dsn: str | None = None,
    write_tx: bool = False,
) -> Iterator[DBCursorWrapper]:
    """Open a transactional cursor wrapper against Postgres, MariaDB, or SQLite."""
    if backend == "postgres" and pg_dsn:
        from .db_adapter import open_postgres_connection

        with open_postgres_connection(pg_dsn) as pg_cur:
            yield DBCursorWrapper("postgres", pg_cur)
        return
    if backend == "mariadb" and mariadb_config is not None and pymysql is not None:
        conn = pymysql.connect(
            host=mariadb_config["host"],
            port=int(mariadb_config["port"]),
            user=mariadb_config["user"],
            password=mariadb_config["password"],
            database=mariadb_config["database"],
            charset="utf8mb4",
            cursorclass=pymysql.cursors.DictCursor,
            autocommit=False,
            connect_timeout=10,
            read_timeout=15,
            write_timeout=15,
        )
        try:
            cur = conn.cursor()
            yield DBCursorWrapper("mariadb", cur)
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()
        return

    conn_sq = sqlite3.connect(str(sqlite_path), timeout=15.0, isolation_level=None if write_tx else "")
    conn_sq.row_factory = sqlite3.Row
    conn_sq.execute("PRAGMA journal_mode=WAL")
    conn_sq.execute("PRAGMA busy_timeout=15000")
    try:
        if write_tx:
            conn_sq.execute("BEGIN IMMEDIATE")
        cur_sq = conn_sq.cursor()
        yield DBCursorWrapper("sqlite", cur_sq)
        if write_tx:
            conn_sq.execute("COMMIT")
        else:
            conn_sq.commit()
    except Exception:
        if write_tx:
            if conn_sq.in_transaction:
                conn_sq.execute("ROLLBACK")
        else:
            conn_sq.rollback()
        raise
    finally:
        conn_sq.close()


def _ensure_columns(cur: DBCursorWrapper, backend: str) -> None:
    existing: set[str] = set()
    if backend == "mariadb":
        cur.execute(
            "SELECT COLUMN_NAME AS col FROM information_schema.COLUMNS "
            "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scrum_tasks'"
        )
        for row in cur.fetchall():
            col = str(row.get("col") or row.get("COLUMN_NAME") or "").strip().lower()
            if col:
                existing.add(col)
    else:
        cur.execute("PRAGMA table_info(scrum_tasks)")
        for row in cur.fetchall():
            col = str(row.get("name") or "").strip().lower()
            if col:
                existing.add(col)

    for col_name, sqlite_def, mariadb_def in EXTRA_COLUMNS:
        if col_name.lower() in existing:
            continue
        col_def = mariadb_def if backend == "mariadb" else sqlite_def
        cur.execute(f"ALTER TABLE scrum_tasks ADD COLUMN {col_name} {col_def}")


def init_sqlite_schema(sqlite_path: Path) -> None:
    """Create SQLite Scrum tables, counters, and indexes idempotently."""
    sqlite_path.parent.mkdir(parents=True, exist_ok=True)
    with open_db_connection("sqlite", sqlite_path, None) as cur:
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_tasks (
                task_id TEXT PRIMARY KEY,
                title TEXT NOT NULL,
                repo_path TEXT NOT NULL DEFAULT '',
                prompt TEXT NOT NULL,
                raw_prompt TEXT NOT NULL,
                priority TEXT NOT NULL DEFAULT 'P2',
                status TEXT NOT NULL DEFAULT 'backlog',
                model TEXT NOT NULL DEFAULT 'hydrogen',
                thinking_level TEXT NOT NULL DEFAULT 'medium',
                schedule_at REAL,
                cron_expr TEXT NOT NULL DEFAULT '',
                session_id TEXT,
                thread_id TEXT,
                prefilter_mode TEXT NOT NULL DEFAULT 'auto',
                error_summary TEXT NOT NULL DEFAULT '',
                resume_after REAL,
                created_at REAL NOT NULL,
                updated_at REAL NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_subtasks (
                subtask_id TEXT PRIMARY KEY,
                task_id TEXT NOT NULL,
                prompt TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'pending',
                acp_queue_id TEXT,
                created_at REAL NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_settings (
                setting_key TEXT PRIMARY KEY,
                value_json TEXT NOT NULL,
                updated_at REAL NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_comments (
                comment_id TEXT PRIMARY KEY,
                task_id TEXT NOT NULL,
                author TEXT NOT NULL DEFAULT 'agent',
                visibility TEXT NOT NULL DEFAULT 'internal',
                kind TEXT NOT NULL DEFAULT 'note',
                body TEXT NOT NULL,
                github_comment_id TEXT NOT NULL DEFAULT '',
                synced_at REAL,
                created_at REAL NOT NULL
            )
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_prefix_counters (
                prefix TEXT PRIMARY KEY,
                next_seq INTEGER NOT NULL DEFAULT 1
            )
            """
        )
        _ensure_columns(cur, "sqlite")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_status_prio ON scrum_tasks(status, priority, created_at)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_issue_key ON scrum_tasks(issue_key)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_fingerprint ON scrum_tasks(fingerprint)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_subtasks_task ON scrum_subtasks(task_id, created_at)")
        cur.execute("CREATE INDEX IF NOT EXISTS idx_scrum_comments_task ON scrum_comments(task_id, created_at)")


def init_mariadb_schema(sqlite_path: Path, cfg: dict[str, Any]) -> None:
    """Create MariaDB database, Scrum tables, counters, and indexes idempotently."""
    assert pymysql is not None
    conn = pymysql.connect(
        host=cfg["host"],
        port=int(cfg["port"]),
        user=cfg["user"],
        password=cfg["password"],
        charset="utf8mb4",
        autocommit=True,
        connect_timeout=10,
        read_timeout=15,
        write_timeout=15,
    )
    try:
        with conn.cursor() as cur:
            db_name = cfg["database"].replace("`", "")
            cur.execute(f"CREATE DATABASE IF NOT EXISTS `{db_name}` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci")
    finally:
        conn.close()

    with open_db_connection("mariadb", sqlite_path, cfg) as cur:
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_tasks (
                task_id VARCHAR(64) PRIMARY KEY,
                title VARCHAR(255) NOT NULL,
                repo_path VARCHAR(512) NOT NULL DEFAULT '',
                prompt MEDIUMTEXT NOT NULL,
                raw_prompt MEDIUMTEXT NOT NULL,
                priority VARCHAR(8) NOT NULL DEFAULT 'P2',
                status VARCHAR(32) NOT NULL DEFAULT 'backlog',
                model VARCHAR(128) NOT NULL DEFAULT 'hydrogen',
                thinking_level VARCHAR(32) NOT NULL DEFAULT 'medium',
                schedule_at DOUBLE NULL,
                cron_expr VARCHAR(64) NOT NULL DEFAULT '',
                session_id VARCHAR(128) NULL,
                thread_id VARCHAR(64) NULL,
                prefilter_mode VARCHAR(32) NOT NULL DEFAULT 'auto',
                error_summary TEXT NOT NULL DEFAULT '',
                resume_after DOUBLE NULL,
                created_at DOUBLE NOT NULL,
                updated_at DOUBLE NOT NULL,
                INDEX idx_scrum_status_prio (status, priority, created_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_subtasks (
                subtask_id VARCHAR(64) PRIMARY KEY,
                task_id VARCHAR(64) NOT NULL,
                prompt MEDIUMTEXT NOT NULL,
                status VARCHAR(32) NOT NULL DEFAULT 'pending',
                acp_queue_id VARCHAR(128) NULL,
                created_at DOUBLE NOT NULL,
                INDEX idx_subtasks_task (task_id, created_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_settings (
                setting_key VARCHAR(128) PRIMARY KEY,
                value_json MEDIUMTEXT NOT NULL,
                updated_at DOUBLE NOT NULL
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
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
                body MEDIUMTEXT NOT NULL,
                github_comment_id VARCHAR(128) NOT NULL DEFAULT '',
                synced_at DOUBLE NULL,
                created_at DOUBLE NOT NULL,
                INDEX idx_scrum_comments_task (task_id, created_at)
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """
        )
        cur.execute(
            """
            CREATE TABLE IF NOT EXISTS scrum_prefix_counters (
                prefix VARCHAR(16) PRIMARY KEY,
                next_seq INT NOT NULL DEFAULT 1
            ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4
            """
        )
        _ensure_columns(cur, "mariadb")
        cur.execute(
            "SELECT INDEX_NAME AS idx FROM information_schema.STATISTICS "
            "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'scrum_tasks'"
        )
        existing_idx = {str(r.get("idx") or r.get("INDEX_NAME") or "").lower() for r in cur.fetchall()}
        if "idx_scrum_issue_key" not in existing_idx:
            cur.execute("CREATE INDEX idx_scrum_issue_key ON scrum_tasks(issue_key)")
        if "idx_scrum_fingerprint" not in existing_idx:
            cur.execute("CREATE INDEX idx_scrum_fingerprint ON scrum_tasks(fingerprint)")

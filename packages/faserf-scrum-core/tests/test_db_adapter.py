"""Tests for faserf-scrum-core multi-DB adapter and offline SQLite outbox."""

from __future__ import annotations

import json
import sqlite3
from pathlib import Path
from typing import Any

from faserf_scrum_core import (
    VALID_STATUSES,
    UnifiedScrumStore,
    enqueue_outbox,
    pending_outbox_count,
    redact_dsn,
    replay_outbox,
    resolve_pg_dsn,
)
from faserf_scrum_core.db_adapter import sqlite_def_to_pg, write_task_outbox_fallback


def test_statuses_and_dsn_helpers(monkeypatch: Any) -> None:
    assert "idea" in VALID_STATUSES and "triage" in VALID_STATUSES
    monkeypatch.setenv("SCRUM_PG_DSN", "postgresql://user:supersecret@db.local:5432/faserf_scrum")
    assert resolve_pg_dsn().startswith("postgresql://")
    meta = redact_dsn(resolve_pg_dsn())
    assert meta == {"host": "db.local", "port": 5432, "database": "faserf_scrum"}
    assert "supersecret" not in json.dumps(meta)
    assert sqlite_def_to_pg("REAL") == "DOUBLE PRECISION"


def test_outbox_coalescing_and_fallback_write(tmp_path: Path) -> None:
    db = tmp_path / "cache.db"
    enqueue_outbox(db, "upsert", "scrum_tasks", "task_id", "scr_1", {"task_id": "scr_1", "title": "v1"})
    enqueue_outbox(db, "upsert", "scrum_tasks", "task_id", "scr_1", {"task_id": "scr_1", "title": "v2"})
    assert pending_outbox_count(db) == 1

    write_task_outbox_fallback(
        db,
        "upsert",
        "scr_2",
        {
            "task_id": "scr_2",
            "title": "Offline task",
            "prompt": "do thing",
            "raw_prompt": "do thing",
            "created_at": 1.0,
            "updated_at": 2.0,
        },
    )
    assert pending_outbox_count(db) == 2
    conn = sqlite3.connect(str(db))
    row = conn.execute("SELECT title FROM scrum_tasks WHERE task_id='scr_2'").fetchone()
    conn.close()
    assert row is not None and row[0] == "Offline task"


def test_outbox_replay_backoff_and_success(tmp_path: Path, monkeypatch: Any) -> None:
    from faserf_scrum_core import db_adapter

    db = tmp_path / "replay.db"
    enqueue_outbox(db, "upsert", "scrum_tasks", "task_id", "scr_1", {"task_id": "scr_1", "title": "Hello"})
    executed: list[tuple[str, tuple[Any, ...]]] = []

    class _FakeCur:
        def execute(self, sql: str, params: tuple[Any, ...]) -> None:
            executed.append((sql, params))

    class _Ctx:
        def __init__(self, fail: bool) -> None:
            self._fail = fail

        def __enter__(self) -> _FakeCur:
            if self._fail:
                raise RuntimeError("pg down")
            return _FakeCur()

        def __exit__(self, *args: Any) -> None:
            return None

    monkeypatch.setattr(db_adapter, "open_postgres_connection", lambda _dsn: _Ctx(True))
    res_fail = replay_outbox(db, "postgres", pg_dsn="postgresql://x/y")
    assert res_fail["replayed"] == 0 and res_fail["remaining"] == 1
    assert "pg down" in res_fail["errors"][0]

    monkeypatch.setattr(db_adapter, "open_postgres_connection", lambda _dsn: _Ctx(False))
    res_ok = replay_outbox(db, "postgres", pg_dsn="postgresql://x/y", ignore_backoff=True)
    assert res_ok["replayed"] == 1 and res_ok["remaining"] == 0
    assert executed and "ON CONFLICT (task_id) DO UPDATE" in executed[0][0]


def test_store_new_fields_and_db_mode(tmp_path: Path) -> None:
    store = UnifiedScrumStore(sqlite_path=tmp_path / "s.db", force_sqlite=True)
    info = store.backend_info()
    assert info["db_mode"] == "sqlite" and info["pending_outbox"] == 0
    task = store.upsert_task(
        {
            "title": "Test idea",
            "prompt": "Explore vibe kanban",
            "status": "idea",
            "paseo_provider": "kilo-acp",
            "paseo_mode": "code",
            "idea_tags": ["ux", "board"],
            "sandbox_evidence": {"target": "ha-dev", "status": "passed"},
        }
    )
    assert task["status"] == "idea"
    assert task["paseo_provider"] == "kilo-acp"
    assert task["idea_tags"] == ["ux", "board"]
    assert task["sandbox_evidence"]["target"] == "ha-dev"

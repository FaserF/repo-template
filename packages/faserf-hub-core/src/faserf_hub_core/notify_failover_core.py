"""SQLite-backed retry outbox and TTL dedup cache for notification failover."""

from __future__ import annotations

import json
import sqlite3
import time
from pathlib import Path
from typing import Any


class TtlDedupCache:
    """Bounded in-memory TTL deduplication cache for failover notifications."""

    def __init__(self, *, default_ttl_s: float = 30.0, max_entries: int = 512) -> None:
        self._default_ttl_s = default_ttl_s
        self._max_entries = max_entries
        self._entries: dict[str, float] = {}

    def seen_recently(self, key: str, *, ttl_s: float | None = None, now: float | None = None) -> bool:
        ts = time.time() if now is None else now
        ttl = self._default_ttl_s if ttl_s is None else ttl_s
        self._prune(ts)
        prev = self._entries.get(key)
        if prev is not None and (ts - prev) < ttl:
            return True
        self._entries[key] = ts
        if len(self._entries) > self._max_entries:
            oldest_key = min(self._entries, key=self._entries.__getitem__)
            self._entries.pop(oldest_key, None)
        return False

    def _prune(self, now: float) -> None:
        cutoff = now - max(self._default_ttl_s, 300.0)
        expired = [k for k, ts in self._entries.items() if ts < cutoff]
        for k in expired:
            self._entries.pop(k, None)


class NotifyFailoverOutbox:
    """SQLite-backed retry outbox with exponential backoff scheduling."""

    def __init__(self, db_path: str | Path, *, table_name: str = "ha_telegram_outbox") -> None:
        if not table_name.isidentifier():
            raise ValueError(f"invalid table_name: {table_name}")
        self.db_path = Path(db_path)
        self.table_name = table_name

    def ensure_schema(self) -> None:
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        with sqlite3.connect(self.db_path, timeout=10.0) as conn:
            conn.execute(
                f"CREATE TABLE IF NOT EXISTS {self.table_name} "
                "(id INTEGER PRIMARY KEY AUTOINCREMENT, method TEXT NOT NULL, payload_json TEXT NOT NULL, "
                "attempts INTEGER NOT NULL DEFAULT 0, next_retry_at REAL NOT NULL, "
                "last_error TEXT NOT NULL DEFAULT '', created_at REAL NOT NULL)"
            )

    def enqueue(
        self,
        method: str,
        payload: dict[str, Any],
        *,
        error: str = "",
        delay_sec: float = 5.0,
        now: float | None = None,
    ) -> int:
        ts = time.time() if now is None else now
        self.ensure_schema()
        with sqlite3.connect(self.db_path, timeout=10.0) as conn:
            cur = conn.execute(
                f"INSERT INTO {self.table_name} "
                "(method, payload_json, attempts, next_retry_at, last_error, created_at) "
                "VALUES (?, ?, 1, ?, ?, ?)",
                (method, json.dumps(payload, ensure_ascii=False), ts + max(1.0, delay_sec), error[:300], ts),
            )
            return int(cur.lastrowid or 0)

    def list_entries(self) -> list[dict[str, Any]]:
        if not self.db_path.is_file():
            return []
        self.ensure_schema()
        with sqlite3.connect(self.db_path, timeout=10.0) as conn:
            rows = conn.execute(
                f"SELECT id, method, payload_json, attempts, next_retry_at, last_error "
                f"FROM {self.table_name} ORDER BY id ASC"
            ).fetchall()
        return [
            {
                "id": r[0],
                "method": r[1],
                "payload": json.loads(r[2]),
                "attempts": r[3],
                "next_retry_at": r[4],
                "last_error": r[5],
            }
            for r in rows
        ]

    def list_due(self, *, now: float | None = None, limit: int = 20) -> list[dict[str, Any]]:
        ts = time.time() if now is None else now
        if not self.db_path.is_file():
            return []
        self.ensure_schema()
        with sqlite3.connect(self.db_path, timeout=10.0) as conn:
            rows = conn.execute(
                f"SELECT id, method, payload_json, attempts, next_retry_at, last_error "
                f"FROM {self.table_name} WHERE next_retry_at <= ? ORDER BY id ASC LIMIT ?",
                (ts, limit),
            ).fetchall()
        return [
            {
                "id": r[0],
                "method": r[1],
                "payload": json.loads(r[2]),
                "attempts": r[3],
                "next_retry_at": r[4],
                "last_error": r[5],
            }
            for r in rows
        ]

    def mark_delivered(self, entry_id: int) -> None:
        if not self.db_path.is_file():
            return
        with sqlite3.connect(self.db_path, timeout=10.0) as conn:
            conn.execute(f"DELETE FROM {self.table_name} WHERE id = ?", (entry_id,))

    def reschedule(
        self,
        entry_id: int,
        attempts: int,
        error: str,
        *,
        max_delay_sec: float = 300.0,
        now: float | None = None,
    ) -> float:
        ts = time.time() if now is None else now
        backoff = min(max_delay_sec, 5.0 * (2 ** max(0, attempts - 1)))
        next_at = ts + backoff
        with sqlite3.connect(self.db_path, timeout=10.0) as conn:
            conn.execute(
                f"UPDATE {self.table_name} SET attempts = ?, next_retry_at = ?, last_error = ? WHERE id = ?",
                (attempts + 1, next_at, error[:300], entry_id),
            )
        return next_at

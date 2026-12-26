"""SQLite-backed Unified Approval Ledger with strict non-destructive auto-reply safety gate."""

from __future__ import annotations

import hashlib
import json
import logging
import re
import sqlite3
import threading
import time
from pathlib import Path
from typing import Any

from config_store import suite_data_dir

logger = logging.getLogger("faserf_agy_suite.unified_approvals")

NON_AUTO_APPROVABLE_SOURCES: frozenset[str] = frozenset({
    "agy_permission",
    "paseo_permission",
    "gaming_pc",
    "guardian",
})

_DEFAULT_DESTRUCTIVE_PATTERNS: tuple[str, ...] = (
    r"\brm\s+-[a-z]*r[a-z]*f\b",
    r"\brm\s+-[a-z]*f[a-z]*r\b",
    r"\bgit\s+push\s+.*--force\b",
    r"\bgit\s+push\s+-f\b",
    r"\bgit\s+reset\s+--hard\b",
    r"\bgit\s+clean\s+-fd",
    r"\bdrop\s+(table|database|schema)\b",
    r"\btruncate\s+table\b",
    r"\bdelete\s+from\b",
    r"\bdestroy\b",
    r"\breboot\b",
    r"\bshutdown\b",
    r"\bpoweroff\b",
    r"\bmkfs\b",
    r"\bformat\s+[a-z]:",
    r"\bchmod\s+777\b",
    r"\biptables\b",
    r"\bdeploy\b",
    r"\bproduction\b",
    r"\bfabian-pc\b",
    r"\bgaming[_\s-]?pc\b",
    r"\bsudo\s+rm\b",
    r"\bdocker\s+(rm|rmi|system\s+prune|volume\s+rm)\b",
    r"\bdelete\b",
    r"\buninstall\b",
    r"\bwipe\b",
    r"\boverwrite\b",
    r"\bcredential",
    r"\bsecret",
    r"\bpassword",
    r"\btoken\b",
)


def is_destructive_prompt(text: str, extra_patterns: list[str] | None = None) -> bool:
    """Return True if prompt text mentions destructive, privileged, or irreversible actions."""
    hay = (text or "").lower()
    if not hay.strip():
        return False
    for pat in _DEFAULT_DESTRUCTIVE_PATTERNS:
        if re.search(pat, hay, re.IGNORECASE):
            return True
    for raw in extra_patterns or []:
        pat = str(raw).strip()
        if not pat:
            continue
        try:
            if re.search(pat, hay, re.IGNORECASE):
                return True
        except re.error:
            if pat.lower() in hay:
                return True
    return False


def make_short_id(dedup_key: str) -> str:
    """Generate a compact 10-char URL-safe approval ID (keeps Telegram callback_data <= 64 bytes)."""
    return hashlib.sha256(dedup_key.encode("utf-8")).hexdigest()[:10]


class ApprovalLedger:
    """Thread-safe SQLite ledger (WAL mode) for AGY, Paseo, Gaming PC, and Guardian approvals."""

    def __init__(self, db_path: Path | str | None = None) -> None:
        self._path = Path(db_path) if db_path else (suite_data_dir() / "approvals.sqlite")
        self._path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.Lock()
        self._conn = sqlite3.connect(str(self._path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        self._init_db()

    def _init_db(self) -> None:
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL;")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS approvals (
                    approval_id TEXT PRIMARY KEY,
                    dedup_key TEXT UNIQUE NOT NULL,
                    source TEXT NOT NULL,
                    node TEXT DEFAULT '',
                    agent_id TEXT DEFAULT '',
                    request_id TEXT DEFAULT '',
                    title TEXT DEFAULT '',
                    prompt TEXT NOT NULL,
                    details TEXT DEFAULT '',
                    destructive INTEGER NOT NULL DEFAULT 1,
                    status TEXT NOT NULL DEFAULT 'pending',
                    decision TEXT DEFAULT '',
                    actor TEXT DEFAULT '',
                    reply_text TEXT DEFAULT '',
                    chat_id TEXT DEFAULT '',
                    message_id INTEGER DEFAULT 0,
                    created_at REAL NOT NULL,
                    updated_at REAL NOT NULL,
                    auto_reply_at REAL,
                    metadata_json TEXT DEFAULT '{}'
                )
                """
            )
            self._conn.execute("CREATE INDEX IF NOT EXISTS idx_appr_status ON approvals(status, auto_reply_at);")
            self._conn.commit()

    def close(self) -> None:
        with self._lock:
            self._conn.close()

    @staticmethod
    def _row_to_dict(row: sqlite3.Row | None) -> dict[str, Any] | None:
        if row is None:
            return None
        d = dict(row)
        d["destructive"] = bool(d["destructive"])
        try:
            d["metadata"] = json.loads(d.pop("metadata_json") or "{}")
        except json.JSONDecodeError:
            d["metadata"] = {}
        return d

    def create_or_dedup(
        self,
        *,
        source: str,
        dedup_key: str,
        prompt: str,
        node: str = "",
        agent_id: str = "",
        request_id: str = "",
        title: str = "",
        details: str = "",
        auto_reply_minutes: int | None = 20,
        idle_auto_reply_enabled: bool = True,
        never_auto_approve_destructive: bool = True,
        extra_destructive_patterns: list[str] | None = None,
        metadata: dict[str, Any] | None = None,
        now_ts: float | None = None,
    ) -> tuple[dict[str, Any], bool]:
        """Insert a new approval record or return existing one if dedup_key matches.

        Returns (record, created).
        """
        now = float(time.time() if now_ts is None else now_ts)
        norm_source = str(source).strip().lower()
        force_non_auto = norm_source in NON_AUTO_APPROVABLE_SOURCES
        destructive = (
            force_non_auto
            or is_destructive_prompt(f"{title}\n{prompt}\n{details}", extra_destructive_patterns)
        )
        # Hard invariant: permission gates, gaming_pc, guardian, and destructive prompts NEVER get auto_reply_at.
        auto_allowed = (
            idle_auto_reply_enabled
            and not force_non_auto
            and (not destructive if never_auto_approve_destructive else True)
            and auto_reply_minutes is not None
            and auto_reply_minutes > 0
        )
        if force_non_auto or destructive:
            auto_allowed = False
        auto_reply_at = (now + int(auto_reply_minutes) * 60) if auto_allowed else None
        aid = make_short_id(dedup_key)

        with self._lock:
            existing = self._conn.execute(
                "SELECT * FROM approvals WHERE dedup_key = ?", (dedup_key,)
            ).fetchone()
            if existing is not None:
                return self._row_to_dict(existing) or {}, False
            # Handle rare 10-hex collision deterministically
            if self._conn.execute("SELECT 1 FROM approvals WHERE approval_id = ?", (aid,)).fetchone():
                aid = hashlib.sha256(f"{dedup_key}:{now}".encode()).hexdigest()[:10]
            self._conn.execute(
                """
                INSERT INTO approvals (
                    approval_id, dedup_key, source, node, agent_id, request_id,
                    title, prompt, details, destructive, status, created_at, updated_at,
                    auto_reply_at, metadata_json
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'pending', ?, ?, ?, ?)
                """,
                (
                    aid, dedup_key, norm_source, node, agent_id, request_id,
                    title[:160], prompt[:2000], details[:2000], 1 if destructive else 0,
                    now, now, auto_reply_at, json.dumps(metadata or {}, ensure_ascii=False),
                ),
            )
            self._conn.commit()
            row = self._conn.execute("SELECT * FROM approvals WHERE approval_id = ?", (aid,)).fetchone()
        return self._row_to_dict(row) or {}, True

    def get(self, approval_id: str) -> dict[str, Any] | None:
        with self._lock:
            row = self._conn.execute(
                "SELECT * FROM approvals WHERE approval_id = ?", (approval_id,)
            ).fetchone()
        return self._row_to_dict(row)

    def list_pending(self, *, source: str | None = None, limit: int = 50) -> list[dict[str, Any]]:
        with self._lock:
            if source:
                rows = self._conn.execute(
                    "SELECT * FROM approvals WHERE status = 'pending' AND source = ? ORDER BY created_at DESC LIMIT ?",
                    (source.strip().lower(), limit),
                ).fetchall()
            else:
                rows = self._conn.execute(
                    "SELECT * FROM approvals WHERE status = 'pending' ORDER BY created_at DESC LIMIT ?",
                    (limit,),
                ).fetchall()
        return [self._row_to_dict(r) for r in rows if r is not None]

    def attach_message(self, approval_id: str, chat_id: str | int, message_id: int) -> None:
        with self._lock:
            self._conn.execute(
                "UPDATE approvals SET chat_id = ?, message_id = ?, updated_at = ? WHERE approval_id = ?",
                (str(chat_id), int(message_id), time.time(), approval_id),
            )
            self._conn.commit()

    def resolve(
        self,
        approval_id: str,
        decision: str,
        actor: str,
        *,
        reply_text: str = "",
        now_ts: float | None = None,
    ) -> dict[str, Any] | None:
        now = float(time.time() if now_ts is None else now_ts)
        with self._lock:
            cur = self._conn.execute(
                """
                UPDATE approvals
                SET status = 'resolved', decision = ?, actor = ?, reply_text = ?, auto_reply_at = NULL, updated_at = ?
                WHERE approval_id = ? AND status = 'pending'
                """,
                (decision, actor, reply_text[:2000], now, approval_id),
            )
            self._conn.commit()
            if cur.rowcount == 0:
                return None
            row = self._conn.execute("SELECT * FROM approvals WHERE approval_id = ?", (approval_id,)).fetchone()
        return self._row_to_dict(row)

    def expire_stale(self, ttl_minutes: int = 1440, *, now_ts: float | None = None) -> int:
        now = float(time.time() if now_ts is None else now_ts)
        cutoff = now - max(1, ttl_minutes) * 60
        with self._lock:
            cur = self._conn.execute(
                "UPDATE approvals SET status = 'expired', auto_reply_at = NULL, updated_at = ? WHERE status = 'pending' AND created_at < ?",
                (now, cutoff),
            )
            self._conn.commit()
            return int(cur.rowcount)

    def pop_due_safe_auto_replies(self, *, now_ts: float | None = None) -> list[dict[str, Any]]:
        """Return pending NON-DESTRUCTIVE, NON-PERMISSION approvals whose grace timer elapsed.

        Double-checked in SQL AND Python: NEVER returns destructive or gated sources.
        """
        now = float(time.time() if now_ts is None else now_ts)
        excluded = tuple(sorted(NON_AUTO_APPROVABLE_SOURCES))
        placeholders = ",".join("?" for _ in excluded)
        with self._lock:
            rows = self._conn.execute(
                f"""
                SELECT * FROM approvals
                WHERE status = 'pending'
                  AND destructive = 0
                  AND source NOT IN ({placeholders})
                  AND auto_reply_at IS NOT NULL
                  AND auto_reply_at <= ?
                ORDER BY auto_reply_at ASC
                """,
                (*excluded, now),
            ).fetchall()
        safe: list[dict[str, Any]] = []
        for row in rows:
            item = self._row_to_dict(row)
            if not item:
                continue
            if item["destructive"] or item["source"] in NON_AUTO_APPROVABLE_SOURCES:
                continue
            if is_destructive_prompt(f"{item['title']}\n{item['prompt']}\n{item['details']}"):
                continue
            safe.append(item)
        return safe


def generate_safe_omniroute_reply(approval: dict[str, Any], *, model: str = "auto/fast") -> str:
    """Draft a brief, cautious reply via OmniRoute for a non-destructive waiting question."""
    from omniroute_client import chat_completion

    prompt = (
        "Draft a concise, safe 1-2 sentence answer to continue an automated coding agent's "
        "NON-DESTRUCTIVE clarifying question. Never authorize destructive actions, deployments, "
        "deletions, or credential changes.\n\n"
        f"Source: {approval.get('source')}\n"
        f"Title: {approval.get('title')}\n"
        f"Question: {approval.get('prompt')}"
    )
    try:
        text = chat_completion(
            prompt,
            model=model,
            system="Output only a brief, safe reply. Never authorize destructive actions.",
            max_tokens=160,
            timeout=15,
        ).strip()
        if text:
            return text[:400]
    except Exception as exc:
        logger.warning("OmniRoute safe auto-reply failed: %s", exc)
    return "Proceed with the safest non-destructive default option and pause before any risky change."

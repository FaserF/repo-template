"""Unified persistent Scrum/Kanban store with internal issue keys and version mapping."""

from __future__ import annotations

import json
import logging
import threading
import time
import uuid
from collections.abc import Iterator
from contextlib import contextmanager
from pathlib import Path
from typing import Any

from . import schema as _schema
from . import store_ops as _ops
from .keys import DEFAULT_REPO_PREFIXES, normalize_repo_slug, resolve_repo_prefix
from .labels import sanitize_labels, set_exclusive_label, status_to_label
from .schema import (
    DEFAULT_SCRUM_SETTINGS,
    PRIORITY_ORDER,
    VALID_STATUSES,
    DBCursorWrapper,
    is_internal_only_task,
)
from .version_map import classify_version_channel

logger = logging.getLogger("faserf_scrum_core.store")

_JSON_LIST_FIELDS = (("labels_json", "labels"), ("affected_versions_json", "affected_versions"), ("commits_json", "commits"))
_JSON_DICT_FIELDS = (("environment_json", "environment"),)


def _hydrate_task(row: dict[str, Any]) -> dict[str, Any]:
    for raw_k, pub_k in _JSON_LIST_FIELDS:
        raw_v = row.get(raw_k)
        if isinstance(raw_v, str) and raw_v.strip():
            try:
                parsed = json.loads(raw_v)
                row[pub_k] = parsed if isinstance(parsed, list) else []
            except ValueError:
                row[pub_k] = []
        else:
            row[pub_k] = raw_v if isinstance(raw_v, list) else []
    for raw_k, pub_k in _JSON_DICT_FIELDS:
        raw_v = row.get(raw_k)
        if isinstance(raw_v, str) and raw_v.strip():
            try:
                parsed = json.loads(raw_v)
                row[pub_k] = parsed if isinstance(parsed, dict) else {}
            except ValueError:
                row[pub_k] = {}
        else:
            row[pub_k] = raw_v if isinstance(raw_v, dict) else {}
    row["internal_only"] = is_internal_only_task(row)
    row["occurrence_count"] = int(row.get("occurrence_count") or 1)
    return row


def _safe_json_str(val: Any, fallback: str) -> str:
    if isinstance(val, str):
        return val
    try:
        return json.dumps(val, ensure_ascii=False, default=str)
    except (TypeError, ValueError):
        return fallback


class UnifiedScrumStore:
    """Thread-safe SQLite/MariaDB Scrum store supporting internal issue IDs & version mapping."""

    def __init__(self, *, sqlite_path: str | Path = "./data/scrum.db", mariadb_config: dict[str, Any] | None = None, force_sqlite: bool = False) -> None:
        self.sqlite_path = Path(sqlite_path)
        self.mariadb_config = None if force_sqlite else mariadb_config
        self.backend = "sqlite"
        self._lock = threading.RLock()
        if self.mariadb_config is not None and _schema.pymysql is not None:
            try:
                _schema.init_mariadb_schema(self.sqlite_path, self.mariadb_config)
                self.backend = "mariadb"
            except Exception as exc:
                logger.warning("MariaDB init failed (%s); falling back to SQLite", exc)
                self.mariadb_config = None
                self.backend = "sqlite"
        if self.backend == "sqlite":
            _schema.init_sqlite_schema(self.sqlite_path)

    def backend_info(self) -> dict[str, Any]:
        if self.backend == "mariadb" and self.mariadb_config:
            return {"backend": "mariadb", "host": self.mariadb_config["host"], "port": self.mariadb_config["port"], "database": self.mariadb_config["database"]}
        return {"backend": "sqlite", "path": str(self.sqlite_path)}

    @contextmanager
    def _conn(self) -> Iterator[DBCursorWrapper]:
        with self._lock, _schema.open_db_connection(self.backend, self.sqlite_path, self.mariadb_config) as cur:
            yield cur

    def get_settings(self) -> dict[str, Any]:
        merged = dict(DEFAULT_SCRUM_SETTINGS)
        merged["repo_prefixes"] = dict(DEFAULT_REPO_PREFIXES)
        with self._conn() as cur:
            cur.execute("SELECT setting_key, value_json FROM scrum_settings")
            for row in cur.fetchall():
                try:
                    merged[str(row["setting_key"])] = json.loads(str(row["value_json"]))
                except ValueError:
                    continue
        return merged

    def update_settings(self, patch: dict[str, Any]) -> dict[str, Any]:
        now = time.time()
        allowed = set(DEFAULT_SCRUM_SETTINGS.keys())
        with self._conn() as cur:
            for k, v in patch.items():
                if k not in allowed:
                    continue
                payload = json.dumps(v, ensure_ascii=False)
                if self.backend == "mariadb":
                    cur.execute("INSERT INTO scrum_settings (setting_key, value_json, updated_at) VALUES (?, ?, ?) ON DUPLICATE KEY UPDATE value_json = VALUES(value_json), updated_at = VALUES(updated_at)", (k, payload, now))
                else:
                    cur.execute("INSERT INTO scrum_settings (setting_key, value_json, updated_at) VALUES (?, ?, ?) ON CONFLICT(setting_key) DO UPDATE SET value_json = excluded.value_json, updated_at = excluded.updated_at", (k, payload, now))
        return self.get_settings()

    def get_repo_prefixes(self) -> dict[str, str]:
        merged = dict(DEFAULT_REPO_PREFIXES)
        stored = self.get_settings().get("repo_prefixes")
        if isinstance(stored, dict):
            for k, v in stored.items():
                nk, nv = normalize_repo_slug(str(k)), str(v or "").strip().upper()
                if nk and nv:
                    merged[nk] = nv
        return merged

    def set_repo_prefixes(self, mapping: dict[str, str]) -> dict[str, str]:
        cleaned = {
            normalize_repo_slug(str(k)): str(v or "").strip().upper()[:6]
            for k, v in mapping.items()
            if normalize_repo_slug(str(k)) and str(v or "").strip().isalpha() and 2 <= len(str(v or "").strip()) <= 6
        }
        self.update_settings({"repo_prefixes": cleaned})
        return self.get_repo_prefixes()

    def allocate_issue_key(self, repo_full_name: str = "") -> str:
        prefix = resolve_repo_prefix(repo_full_name, custom_map=self.get_repo_prefixes())
        with self._conn() as cur:
            cur.execute("SELECT next_seq FROM scrum_prefix_counters WHERE prefix = ?", (prefix,))
            row = cur.fetchone()
            if row is None:
                seq = 1
                cur.execute("INSERT INTO scrum_prefix_counters (prefix, next_seq) VALUES (?, ?)", (prefix, 2))
            else:
                seq = int(row["next_seq"] or 1)
                cur.execute("UPDATE scrum_prefix_counters SET next_seq = ? WHERE prefix = ?", (seq + 1, prefix))
        return f"{prefix}-{seq}"

    def _attach_relations(self, cur: DBCursorWrapper, tasks: list[dict[str, Any]]) -> list[dict[str, Any]]:
        if not tasks:
            return []
        cur.execute("SELECT * FROM scrum_subtasks ORDER BY created_at ASC")
        subs: dict[str, list[dict[str, Any]]] = {}
        for st in cur.fetchall():
            subs.setdefault(str(st["task_id"]), []).append(st)
        cur.execute("SELECT * FROM scrum_comments ORDER BY created_at ASC")
        cmts: dict[str, list[dict[str, Any]]] = {}
        for c in cur.fetchall():
            cmts.setdefault(str(c["task_id"]), []).append(c)
        for t in tasks:
            tid = str(t["task_id"])
            t["subtasks"] = subs.get(tid, [])
            t_cmts = cmts.get(tid, [])
            t["comments"] = t_cmts
            t["comment_count"] = len(t_cmts)
            handoffs = [c for c in t_cmts if c.get("kind") == "handoff"]
            t["latest_handoff"] = str(handoffs[-1]["body"])[:400] if handoffs else ""
            _hydrate_task(t)
        return tasks

    def list_tasks(self, *, status: str | None = None, repo: str | None = None, kind: str | None = None, internal_only: bool | None = None, q: str | None = None, limit: int = 250) -> list[dict[str, Any]]:
        with self._conn() as cur:
            clauses, params = [], []
            if status:
                clauses.append("status = ?")
                params.append(status.lower())
            if repo:
                nr = normalize_repo_slug(repo)
                clauses.append("(LOWER(repo_full_name) LIKE ? OR LOWER(repo_path) LIKE ?)")
                params.extend([f"%{nr}%", f"%{nr}%"])
            if kind:
                clauses.append("LOWER(kind) = ?")
                params.append(kind.lower())
            if internal_only is not None:
                clauses.append("internal_only = ?")
                params.append(1 if internal_only else 0)
            where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
            params.append(max(1, min(limit, 500)))
            cur.execute(f"SELECT * FROM scrum_tasks {where} ORDER BY priority ASC, created_at DESC LIMIT ?", params)
            tasks = self._attach_relations(cur, cur.fetchall())
        if q:
            needle = q.strip().lower()
            tasks = [t for t in tasks if any(needle in str(t.get(f) or "").lower() for f in ("issue_key", "title", "prompt", "repo_full_name"))]
        return tasks

    def get_task(self, key_or_id: str) -> dict[str, Any] | None:
        raw = str(key_or_id or "").strip()
        if not raw:
            return None
        with self._conn() as cur:
            cur.execute("SELECT * FROM scrum_tasks WHERE task_id = ? OR UPPER(issue_key) = UPPER(?) LIMIT 1", (raw, raw))
            row = cur.fetchone()
            return self._attach_relations(cur, [row])[0] if row else None

    def find_task_by_dedup_key(self, dedup_key: str) -> dict[str, Any] | None:
        dk = str(dedup_key or "").strip()
        if not dk:
            return None
        with self._conn() as cur:
            cur.execute("SELECT task_id FROM scrum_tasks WHERE dedup_key = ? LIMIT 1", (dk,))
            row = cur.fetchone()
        return self.get_task(str(row["task_id"])) if row else None

    def find_task_by_fingerprint(self, repo_full_name: str, fingerprint: str, *, open_only: bool = True) -> dict[str, Any] | None:
        fp = str(fingerprint or "").strip()
        if not fp:
            return None
        nr = normalize_repo_slug(repo_full_name)
        with self._conn() as cur:
            if nr:
                cur.execute("SELECT task_id, status FROM scrum_tasks WHERE fingerprint = ? AND LOWER(repo_full_name) = ? ORDER BY created_at DESC", (fp, nr))
            else:
                cur.execute("SELECT task_id, status FROM scrum_tasks WHERE fingerprint = ? ORDER BY created_at DESC", (fp,))
            rows = cur.fetchall()
        for row in rows:
            if open_only and str(row.get("status") or "").lower() == "done":
                continue
            return self.get_task(str(row["task_id"]))
        return None

    def upsert_task(self, data: dict[str, Any]) -> dict[str, Any]:
        now = time.time()
        tid = str(data.get("task_id") or "").strip()
        issue_key = str(data.get("issue_key") or "").strip().upper()
        dedup_key = str(data.get("dedup_key") or "").strip()
        existing = self.get_task(tid) if tid else (self.get_task(issue_key) if issue_key else None)
        if existing is None and dedup_key:
            existing = self.find_task_by_dedup_key(dedup_key)
        if existing is not None:
            tid, issue_key = str(existing["task_id"]), str(existing.get("issue_key") or issue_key)

        settings, base = self.get_settings(), existing or {}
        _val = lambda k, d="": data[k] if k in data else base.get(k, d)  # noqa: E731
        prio = str(_val("priority") or "P2").upper()
        prio = prio if prio in PRIORITY_ORDER else "P2"
        status = str(_val("status") or "backlog").lower()
        status = status if status in VALID_STATUSES else "backlog"
        prompt = str(_val("prompt") or "").strip()
        repo_full = str(_val("repo_full_name") or "").strip()
        if not issue_key:
            issue_key = self.allocate_issue_key(repo_full)

        labels = sanitize_labels(data["labels"] if "labels" in data else _val("labels_json", "[]"))
        if "status" in data or existing is None:
            labels = set_exclusive_label(labels, "status:", status_to_label(status))
        rep_ver = str(_val("reported_version") or "").strip()
        executor = str(_val("executor") or "auto").strip().lower()
        col_values: dict[str, Any] = {
            "title": str(_val("title") or (prompt[:80] or "Untitled Task")).strip()[:255],
            "repo_path": str(_val("repo_path") or "").strip(), "prompt": prompt,
            "raw_prompt": str(_val("raw_prompt") or prompt).strip(), "priority": prio, "status": status,
            "model": str(_val("model") or settings["default_model"]).strip(),
            "thinking_level": str(_val("thinking_level") or settings["default_thinking"]).strip(),
            "schedule_at": _val("schedule_at", None), "cron_expr": str(_val("cron_expr") or "").strip(),
            "session_id": _val("session_id", None), "thread_id": _val("thread_id", None),
            "prefilter_mode": str(_val("prefilter_mode") or "auto").strip(), "error_summary": str(_val("error_summary") or ""),
            "resume_after": _val("resume_after", None), "repo_full_name": repo_full,
            "target_node": str(_val("target_node") or "").strip(), "source": str(_val("source") or "manual").strip() or "manual",
            "skill_preset": str(_val("skill_preset") or "").strip(),
            "autonomy_mode": str(_val("autonomy_mode") or settings.get("default_autonomy_mode") or "branch_pr").strip(),
            "branch_name": str(_val("branch_name") or "").strip(), "pr_url": str(_val("pr_url") or "").strip(),
            "pr_number": _val("pr_number", None), "issue_number": _val("issue_number", None),
            "issue_url": str(_val("issue_url") or "").strip(), "github_project_item_id": str(_val("github_project_item_id") or "").strip(),
            "github_project_number": _val("github_project_number", None), "github_synced_at": _val("github_synced_at", None),
            "claimed_by": str(_val("claimed_by") or "").strip(), "progress_summary": str(_val("progress_summary") or ""),
            "last_heartbeat_at": _val("last_heartbeat_at", None), "dedup_key": str(_val("dedup_key") or "").strip(),
            "executor": executor if executor in ("auto", "agy", "paseo") else "auto",
            "resolved_executor": str(_val("resolved_executor") or "").strip().lower(),
            "escalated_from_paseo": 1 if bool(_val("escalated_from_paseo", 0)) else 0,
            "paseo_session_id": str(_val("paseo_session_id") or "").strip(),
            "issue_key": issue_key, "kind": str(_val("kind") or "task").strip().lower(),
            "severity": str(_val("severity") or "info").strip().lower(),
            "labels_json": _safe_json_str(labels, "[]"), "fingerprint": str(_val("fingerprint") or "").strip(),
            "internal_only": 1 if bool(_val("internal_only", 0)) else 0, "reported_version": rep_ver,
            "reported_channel": str(_val("reported_channel") or classify_version_channel(rep_ver)).strip(),
            "affected_versions_json": _safe_json_str(data["affected_versions"] if "affected_versions" in data else _val("affected_versions_json", "[]"), "[]"),
            "occurrence_count": int(_val("occurrence_count") or 1), "source_app": str(_val("source_app") or "").strip(),
            "environment_json": _safe_json_str(data["environment"] if "environment" in data else _val("environment_json", "{}"), "{}"),
            "fixed_in_commit": str(_val("fixed_in_commit") or "").strip(),
            "commits_json": _safe_json_str(data["commits"] if "commits" in data else _val("commits_json", "[]"), "[]"),
            "fixed_in_version": str(_val("fixed_in_version") or "").strip(), "fixed_channel": str(_val("fixed_channel") or "").strip(),
            "fixed_in_dev_version": str(_val("fixed_in_dev_version") or "").strip(), "fixed_in_beta_version": str(_val("fixed_in_beta_version") or "").strip(),
            "fixed_in_rc_version": str(_val("fixed_in_rc_version") or "").strip(), "fixed_in_stable_version": str(_val("fixed_in_stable_version") or "").strip(),
            "release_url": str(_val("release_url") or "").strip(), "assignee": str(_val("assignee") or "").strip(),
            "complexity_tier": str(_val("complexity_tier") or "").strip(),
            "sanity_score": float(_val("sanity_score")) if _val("sanity_score", None) not in (None, "") else None,
            "design_spec_md": str(_val("design_spec_md") or "").strip(),
            "autopilot_session_id": str(_val("autopilot_session_id") or "").strip(),
        }
        cols = list(col_values.keys())
        with self._conn() as cur:
            if existing is None:
                tid = tid or f"scr_{uuid.uuid4().hex[:12]}"
                all_cols = ["task_id", *cols, "created_at", "updated_at"]
                cur.execute(f"INSERT INTO scrum_tasks ({', '.join(all_cols)}) VALUES ({','.join('?' * len(all_cols))})", (tid, *(col_values[c] for c in cols), now, now))
            else:
                cur.execute(f"UPDATE scrum_tasks SET {', '.join(f'{c} = ?' for c in cols)}, updated_at = ? WHERE task_id = ?", (*(col_values[c] for c in cols), now, tid))
        return self.get_task(tid) or {}

    def delete_task(self, key_or_id: str) -> bool:
        task = self.get_task(key_or_id)
        if not task:
            return False
        tid = str(task["task_id"])
        with self._conn() as cur:
            cur.execute("DELETE FROM scrum_subtasks WHERE task_id = ?", (tid,))
            cur.execute("DELETE FROM scrum_comments WHERE task_id = ?", (tid,))
            cur.execute("DELETE FROM scrum_tasks WHERE task_id = ?", (tid,))
            return cur.rowcount > 0

    def add_subtask(self, key_or_id: str, prompt: str, *, status: str = "pending", acp_queue_id: str | None = None) -> dict[str, Any]:
        task = self.get_task(key_or_id)
        if not task:
            raise ValueError("task_not_found")
        sid, now = f"sub_{uuid.uuid4().hex[:12]}", time.time()
        with self._conn() as cur:
            cur.execute("INSERT INTO scrum_subtasks (subtask_id, task_id, prompt, status, acp_queue_id, created_at) VALUES (?, ?, ?, ?, ?, ?)", (sid, str(task["task_id"]), prompt.strip(), status, acp_queue_id, now))
            cur.execute("SELECT * FROM scrum_subtasks WHERE subtask_id = ?", (sid,))
            return cur.fetchone() or {}

    def update_subtask(self, subtask_id: str, *, status: str | None = None, acp_queue_id: str | None = None) -> None:
        fields = [f"{k} = ?" for k, v in (("status", status), ("acp_queue_id", acp_queue_id)) if v is not None]
        params: list[Any] = [v for v in (status, acp_queue_id) if v is not None]
        if fields:
            params.append(subtask_id)
            with self._conn() as cur:
                cur.execute(f"UPDATE scrum_subtasks SET {', '.join(fields)} WHERE subtask_id = ?", params)

    def add_comment(self, key_or_id: str, body: str, *, author: str = "agent", visibility: str = "internal", kind: str = "note") -> dict[str, Any]:
        task = self.get_task(key_or_id)
        if not task:
            raise ValueError("task_not_found")
        clean = str(body or "").strip()
        if not clean:
            raise ValueError("empty_comment")
        vis = "internal" if is_internal_only_task(task) else (visibility if visibility in ("internal", "external") else "internal")
        cid, now = f"cmt_{uuid.uuid4().hex[:12]}", time.time()
        with self._conn() as cur:
            cur.execute("INSERT INTO scrum_comments (comment_id, task_id, author, visibility, kind, body, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)", (cid, str(task["task_id"]), author[:120], vis, kind[:32], clean[:6000], now))
            cur.execute("SELECT * FROM scrum_comments WHERE comment_id = ?", (cid,))
            return cur.fetchone() or {}

    def list_comments(self, key_or_id: str, *, visibility: str | None = None, unsynced_only: bool = False) -> list[dict[str, Any]]:
        task = self.get_task(key_or_id)
        if not task:
            return []
        clauses, params = ["task_id = ?"], [str(task["task_id"])]
        if visibility in ("internal", "external"):
            clauses.append("visibility = ?")
            params.append(visibility)
        if unsynced_only:
            clauses.append("(github_comment_id = '' OR github_comment_id IS NULL)")
        with self._conn() as cur:
            cur.execute(f"SELECT * FROM scrum_comments WHERE {' AND '.join(clauses)} ORDER BY created_at ASC", params)
            return cur.fetchall()

    def mark_comment_synced(self, comment_id: str, github_comment_id: str) -> None:
        with self._conn() as cur:
            cur.execute("UPDATE scrum_comments SET github_comment_id = ?, synced_at = ? WHERE comment_id = ?", (str(github_comment_id), time.time(), comment_id))

    def report_internal_issue(self, payload: dict[str, Any], *, ui_base_url: str = "") -> dict[str, Any]:
        return _ops.report_internal_issue(self, payload, ui_base_url=ui_base_url)

    def list_open_internal_issues(self, *, repo: str = "", limit: int = 30, ui_base_url: str = "") -> dict[str, Any]:
        return _ops.list_open_internal_issues(self, repo=repo, limit=limit, ui_base_url=ui_base_url)

    def record_commit_event(self, *, repo_full_name: str, commits: list[dict[str, Any]], branch: str = "", repo_version: str = "") -> dict[str, Any]:
        return _ops.record_commit_event(self, repo_full_name=repo_full_name, commits=commits, branch=branch, repo_version=repo_version)

    def promote_release_event(self, *, repo_full_name: str, version: str, channel: str = "", release_url: str = "", tag: str = "", issue_keys: list[str] | None = None) -> dict[str, Any]:
        return _ops.promote_release_event(self, repo_full_name=repo_full_name, version=version, channel=channel, release_url=release_url, tag=tag, issue_keys=issue_keys)

    def approve_proposal(self, key_or_id: str, *, reviewer: str = "user", note: str = "") -> dict[str, Any]:
        return _ops.approve_proposal(self, key_or_id, reviewer=reviewer, note=note)

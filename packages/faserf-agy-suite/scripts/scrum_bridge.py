"""Bridge between faserf-agy-suite (MCP/CLI/Hooks/Mission Control) and AGY Headless Scrum."""

from __future__ import annotations

import json
import logging
import time
from pathlib import Path
from typing import Any

from agy_node_client import _http_json, load_agy_nodes, resolve_agy_node
from project_state import BACKLOG_FILE
from workspace_state import WORKSPACE_DIR

logger = logging.getLogger("faserf_agy_suite.scrum_bridge")


def _call_scrum(
    path: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    node: str | None = None,
    timeout: float = 12.0,
) -> dict[str, Any]:
    try:
        node_cfg = resolve_agy_node(node)
    except RuntimeError as exc:
        return {"ok": False, "error": str(exc)}
    return _http_json(node_cfg, path, method=method, payload=payload, timeout=timeout)


def scrum_list(node: str | None = None, *, timeout: float = 12.0) -> dict[str, Any]:
    """Fetch full Scrum Swarm Board state (tasks, routing, comments, GitHub sync)."""
    return _call_scrum("/api/scrum/state", node=node, timeout=timeout)


def scrum_create(payload: dict[str, Any], *, node: str | None = None) -> dict[str, Any]:
    """Create or dedup-update a Scrum task on the configured AGY node."""
    return _call_scrum("/api/scrum/tasks", method="POST", payload=payload, node=node)


def scrum_claim(
    task_id: str,
    agent_id: str = "suite",
    *,
    branch_name: str = "",
    node: str | None = None,
) -> dict[str, Any]:
    """Claim a Scrum task and emit an external Swarm Handoff comment."""
    body: dict[str, Any] = {"agent_id": agent_id}
    if branch_name:
        body["branch_name"] = branch_name
    return _call_scrum(f"/api/scrum/tasks/{task_id}/claim", method="POST", payload=body, node=node)


def scrum_progress(
    task_id: str,
    summary: str,
    *,
    branch_name: str = "",
    visibility: str = "internal",
    node: str | None = None,
) -> dict[str, Any]:
    """Report progress heartbeat on a Scrum task."""
    body: dict[str, Any] = {"summary": summary, "visibility": visibility}
    if branch_name:
        body["branch_name"] = branch_name
    return _call_scrum(f"/api/scrum/tasks/{task_id}/progress", method="POST", payload=body, node=node)


def scrum_comment(
    task_id: str,
    body: str,
    *,
    visibility: str = "internal",
    kind: str = "note",
    author: str = "suite",
    node: str | None = None,
) -> dict[str, Any]:
    """Post an internal (local-only) or external (GitHub-synced) comment on a Scrum task."""
    vis = visibility if visibility in ("internal", "external") else "internal"
    return _call_scrum(
        f"/api/scrum/tasks/{task_id}/comments",
        method="POST",
        payload={"body": body, "visibility": vis, "kind": kind, "author": author},
        node=node,
    )


def scrum_handoff(
    task_id: str,
    summary: str,
    *,
    next_action: str = "",
    blockers: str = "",
    visibility: str = "external",
    author: str = "suite",
    node: str | None = None,
) -> dict[str, Any]:
    """Post a structured Swarm Handoff note carrying canonical scr_ task ID."""
    lines = [
        f"<!-- agy-scrum-id: {task_id} -->",
        "### Swarm Handoff · `suite`",
        f"- **Scrum ID:** `{task_id}`",
        f"- **Agent:** `{author}`",
        f"- **Summary:** {summary}",
    ]
    if next_action:
        lines.append(f"- **Next Action:** {next_action}")
    if blockers:
        lines.append(f"- **Blockers:** {blockers}")
    return scrum_comment(task_id, "\n".join(lines), visibility=visibility, kind="handoff", author=author, node=node)


def scrum_complete(
    task_id: str,
    *,
    pr_url: str = "",
    branch_name: str = "",
    summary: str = "",
    status: str = "done",
    node: str | None = None,
) -> dict[str, Any]:
    """Complete or move a Scrum task to in_review with optional PR link and handoff."""
    payload: dict[str, Any] = {"status": status}
    if pr_url:
        payload["pr_url"] = pr_url
    if branch_name:
        payload["branch_name"] = branch_name
    if summary:
        payload["summary"] = summary
    return _call_scrum(f"/api/scrum/tasks/{task_id}/complete", method="POST", payload=payload, node=node)


def scrum_github_sync(node: str | None = None) -> dict[str, Any]:
    """Trigger bidirectional GitHub Projects v2 sync on the AGY Scrum node."""
    return _call_scrum("/api/scrum/github/sync", method="POST", node=node)


def scrum_sync_local_backlog(cwd: str | Path = ".", *, node: str | None = None) -> dict[str, Any]:
    """Synchronize `.faserf-swarm/backlog.json` entries with AGY Headless Scrum."""
    bf = Path(cwd) / WORKSPACE_DIR / BACKLOG_FILE
    if not bf.is_file():
        return {"ok": True, "synced": 0, "reason": "no_local_backlog"}
    try:
        data = json.loads(bf.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        return {"ok": False, "error": f"backlog_read_error:{exc}"}
    items = data.get("items") if isinstance(data, dict) else (data if isinstance(data, list) else [])
    synced = 0
    for item in items:
        if not isinstance(item, dict) or item.get("status") == "done":
            continue
        title = str(item.get("title") or item.get("summary") or "").strip()
        if not title:
            continue
        res = scrum_create(
            {
                "task_id": str(item.get("scrum_task_id") or ""),
                "title": title[:180],
                "prompt": str(item.get("prompt") or title),
                "priority": str(item.get("priority") or "P2"),
                "status": "planned" if item.get("status") == "ready" else "backlog",
                "repo_path": str(Path(cwd).resolve()),
                "source": "fswarm_backlog",
                "dedup_key": f"backlog:{Path(cwd).name}:{item.get('id') or title[:40]}",
            },
            node=node,
        )
        task = res.get("task") if isinstance(res, dict) else None
        if isinstance(task, dict) and task.get("task_id"):
            item["scrum_task_id"] = str(task["task_id"])
            item["updated_at"] = time.time()
            synced += 1
    if synced:
        bf.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return {"ok": True, "synced": synced}


def fetch_repo_active_scrum_context(cwd: str | Path = ".", *, timeout: float = 1.5) -> str:
    """Best-effort fast SessionStart summary of active Scrum tasks & latest Swarm Handoff."""
    if not load_agy_nodes():
        return ""
    res = scrum_list(timeout=timeout)
    if not res.get("ok") or not isinstance(res.get("tasks"), list):
        return ""
    repo_name = Path(cwd).name.lower() if cwd else ""
    active = [
        t for t in res["tasks"]
        if isinstance(t, dict)
        and t.get("status") in ("planned", "queued", "running", "in_review", "paused_quota")
        and (not repo_name or repo_name in str(t.get("repo_path") or "").lower() or repo_name in str(t.get("repo_full_name") or "").lower())
    ]
    if not active:
        return ""
    parts = [f"[SCRUM SWARM] {len(active)} active task(s) for {Path(cwd).name}:"]
    for t in active[:3]:
        handoff = str(t.get("latest_handoff") or t.get("progress_summary") or "").replace("\n", " ")[:120]
        parts.append(f"- {t.get('task_id')} [{t.get('status')}/{t.get('resolved_executor') or t.get('executor') or 'auto'}] {t.get('title')}{(' | ' + handoff) if handoff else ''}")
    return "\n".join(parts)

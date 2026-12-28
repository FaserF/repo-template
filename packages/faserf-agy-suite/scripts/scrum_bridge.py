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


def _parse_mcp_scrum_result(result: Any) -> dict[str, Any]:
    """Extract JSON dict from an MCPHub tools/call result envelope."""
    if isinstance(result, dict):
        if "ok" in result or "tasks" in result:
            return result
        content = result.get("content")
        if isinstance(content, list):
            for item in content:
                if isinstance(item, dict) and item.get("type") == "text":
                    raw = str(item.get("text") or "").strip()
                    if raw:
                        parsed = json.loads(raw)
                        if isinstance(parsed, dict):
                            return parsed
    return {}


def _has_mcphub_configured() -> bool:
    from config_store import load_config

    return bool(str(load_config().get("services", {}).get("mcphub_url") or "").strip())


def _call_scrum_mcphub_fallback(
    path: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    timeout: float = 12.0,
) -> dict[str, Any] | None:
    """Fallback to MCPHub agy-fleet Scrum tools when no direct AGY HTTP node is configured."""
    if not _has_mcphub_configured():
        return None
    clean_path = "/" + path.strip("/")
    verb = method.upper()
    tool_name = ""
    tool_args: dict[str, Any] = {}
    if verb == "GET" and clean_path == "/api/scrum/state":
        tool_name = "agy-fleet-fleet_scrum_list"
    elif verb == "POST" and clean_path == "/api/scrum/tasks":
        tool_name = "agy-fleet-fleet_scrum_create"
        allowed = (
            "title", "prompt", "repo_path", "repo_full_name", "priority",
            "status", "executor", "skill_preset", "target_node", "dedup_key",
        )
        tool_args = {k: v for k, v in (payload or {}).items() if k in allowed and v not in (None, "")}
    elif verb == "POST" and clean_path.startswith("/api/scrum/tasks/") and clean_path.endswith("/comments"):
        parts = clean_path.split("/")
        if len(parts) == 6 and parts[4]:
            tool_name = "agy-fleet-fleet_scrum_comment"
            body = payload or {}
            tool_args = {
                "task_id": parts[4],
                "body": str(body.get("body") or ""),
                "visibility": str(body.get("visibility") or "internal"),
                "kind": str(body.get("kind") or "note"),
                "author": str(body.get("author") or "suite"),
            }
    elif verb == "POST" and clean_path == "/api/scrum/github/sync":
        tool_name = "agy-fleet-fleet_scrum_sync_github"
    if not tool_name:
        return None
    try:
        from mcphub_proxy import call_mcphub_tool

        res = call_mcphub_tool(tool_name, tool_args, timeout_s=max(5, int(timeout)))
        if not res.get("ok"):
            logger.debug("MCPHub Scrum fallback %s failed: %s", tool_name, res.get("error"))
            return None
        parsed = _parse_mcp_scrum_result(res.get("result"))
        return parsed if parsed else None
    except (OSError, ValueError, RuntimeError) as exc:
        logger.debug("MCPHub Scrum fallback %s error: %s", tool_name, exc)
        return None


def _call_scrum(
    path: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    node: str | None = None,
    timeout: float = 12.0,
) -> dict[str, Any]:
    import os
    import urllib.error
    import urllib.request

    from config_store import load_config

    cfg = load_config()
    scrum_cfg = cfg.get("modules", {}).get("scrum") if isinstance(cfg.get("modules"), dict) else {}
    cevlon_url = str(os.environ.get("CEVLON_SCRUM_URL") or (scrum_cfg or {}).get("cevlon_url") or "").strip().rstrip("/")
    cevlon_tok = str(os.environ.get("CEVLON_SCRUM_TOKEN") or (scrum_cfg or {}).get("cevlon_token") or "").strip()
    if cevlon_url and not node:
        url = f"{cevlon_url}/{path.lstrip('/')}"
        headers = {"Accept": "application/json", "Content-Type": "application/json"}
        if cevlon_tok:
            headers["Authorization"] = f"Bearer {cevlon_tok}"
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8") if payload is not None else None
        req = urllib.request.Request(url, data=data, headers=headers, method=method.upper())
        try:
            with urllib.request.urlopen(req, timeout=timeout) as resp:
                raw = resp.read().decode("utf-8")
                return json.loads(raw) if raw.strip() else {"ok": True}
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, ValueError) as exc:
            logger.debug("Cevlon Scrum Hub %s failed (%s); falling back to AGY node", path, exc)

    try:
        node_cfg = resolve_agy_node(node)
    except RuntimeError as exc:
        if not node:
            fallback = _call_scrum_mcphub_fallback(path, method=method, payload=payload, timeout=timeout)
            if fallback is not None:
                return fallback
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


def scrum_propose_epic(
    title: str,
    prompt: str,
    *,
    repo_full_name: str = "",
    repo_path: str = "",
    sanity_score: float = 0.80,
    design_spec_md: str = "",
    autopilot_session_id: str = "",
    node: str | None = None,
) -> dict[str, Any]:
    """Create or update a planned complex-epic proposal on the Scrum Board."""
    return scrum_create(
        {
            "title": str(title)[:180],
            "prompt": str(prompt or title),
            "repo_full_name": repo_full_name,
            "repo_path": repo_path,
            "kind": "proposal",
            "status": "planned",
            "priority": "P2",
            "labels": ["proposal", "status:ai-ready"],
            "complexity_tier": "complex_epic",
            "sanity_score": float(sanity_score),
            "design_spec_md": str(design_spec_md or ""),
            "autopilot_session_id": str(autopilot_session_id or ""),
            "source": "autopilot",
        },
        node=node,
    )


def scrum_approve_proposal(
    task_id: str,
    *,
    reviewer: str = "user",
    note: str = "",
    dispatch: bool = True,
    node: str | None = None,
) -> dict[str, Any]:
    """Approve a planned proposal/epic into the queued execution lane."""
    return _call_scrum(
        f"/api/scrum/tasks/{task_id}/approve",
        method="POST",
        payload={"reviewer": reviewer, "note": note, "dispatch": dispatch},
        node=node,
    )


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
    if not load_agy_nodes() and not _has_mcphub_configured():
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

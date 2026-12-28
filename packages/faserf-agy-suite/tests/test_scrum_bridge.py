"""Unit tests for faserf-agy-suite Scrum Swarm Board bridge & MCP handlers."""

from __future__ import annotations

import json
import sys
from pathlib import Path
from typing import Any
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

import mcp_scrum_handlers as msh
import scrum_bridge as sb


def test_scrum_handoff_and_visibility_defaults() -> None:
    calls: list[tuple[str, str, dict[str, Any] | None]] = []

    def _fake_http(_node: dict[str, Any], path: str, *, method: str = "GET", payload: dict[str, Any] | None = None, timeout: float = 12.0) -> dict[str, Any]:
        del timeout
        calls.append((method, path, payload))
        return {"ok": True, "tasks": [{"task_id": "scr_1", "status": "planned", "title": "Test", "repo_path": "/work/demo", "latest_handoff": "ready"}]}

    with patch.object(sb, "resolve_agy_node", return_value={"name": "local", "url": "http://127.0.0.1:7681", "token": ""}), \
         patch.object(sb, "load_agy_nodes", return_value=[{"name": "local", "url": "http://127.0.0.1:7681"}]), \
         patch.object(sb, "_http_json", side_effect=_fake_http):
        res = sb.scrum_handoff("scr_1", "Halfway done", next_action="Run tests")
        assert res["ok"] is True
        assert calls[-1][1] == "/api/scrum/tasks/scr_1/comments"
        assert calls[-1][2]["visibility"] == "external"
        assert calls[-1][2]["kind"] == "handoff"
        assert "<!-- agy-scrum-id: scr_1 -->" in calls[-1][2]["body"]

        ctx = sb.fetch_repo_active_scrum_context("/work/demo")
        assert "scr_1" in ctx

        cmt = msh.handle_scrum_mcp_tool("suite_scrum_comment", {"task_id": "scr_1", "body": "local note"})
        assert cmt is not None and cmt["ok"] is True
        assert calls[-1][2]["visibility"] == "internal"


def test_scrum_sync_local_backlog(tmp_path: Path) -> None:
    ws = tmp_path / ".faserf-swarm"
    ws.mkdir()
    bf = ws / "backlog.json"
    bf.write_text(json.dumps({"items": [{"id": "b1", "title": "Fix ci", "status": "ready"}]}), encoding="utf-8")

    with patch.object(sb, "resolve_agy_node", return_value={"name": "local", "url": "http://127.0.0.1:7681", "token": ""}), \
         patch.object(sb, "_http_json", return_value={"ok": True, "task": {"task_id": "scr_abc123"}}):
        res = sb.scrum_sync_local_backlog(tmp_path)
        assert res == {"ok": True, "synced": 1}
    saved = json.loads(bf.read_text(encoding="utf-8"))
    assert saved["items"][0]["scrum_task_id"] == "scr_abc123"


def test_scrum_mcphub_fallback_when_no_agy_nodes() -> None:
    seen: list[tuple[str, dict[str, Any]]] = []

    def _fake_mcp(tool_name: str, arguments: dict[str, Any], *, timeout_s: int = 30) -> dict[str, Any]:
        del timeout_s
        seen.append((tool_name, arguments))
        if tool_name == "agy-fleet-fleet_scrum_list":
            payload = {"ok": True, "tasks": [{"task_id": "scr_m1", "status": "planned", "title": "MCP task", "repo_path": "/work/demo"}]}
        else:
            payload = {"ok": True, "task": {"task_id": "scr_m2"}}
        return {"ok": True, "result": {"content": [{"type": "text", "text": json.dumps(payload)}]}}

    with patch.object(sb, "resolve_agy_node", side_effect=RuntimeError("No AGY Headless nodes configured")), \
         patch.object(sb, "load_agy_nodes", return_value=[]), \
         patch.object(sb, "_has_mcphub_configured", return_value=True), \
         patch("mcphub_proxy.call_mcphub_tool", side_effect=_fake_mcp):
        listed = sb.scrum_list()
        assert listed["ok"] is True and listed["tasks"][0]["task_id"] == "scr_m1"

        created = sb.scrum_create({"title": "New", "prompt": "Do it", "kind": "proposal", "priority": "P1"})
        assert created["ok"] is True
        assert seen[-1][0] == "agy-fleet-fleet_scrum_create"
        assert "kind" not in seen[-1][1] and seen[-1][1]["priority"] == "P1"

        cmt = sb.scrum_comment("scr_m1", "hi", visibility="internal")
        assert cmt["ok"] is True
        assert seen[-1][0] == "agy-fleet-fleet_scrum_comment"

        synced = sb.scrum_github_sync()
        assert synced["ok"] is True
        assert seen[-1][0] == "agy-fleet-fleet_scrum_sync_github"

        ctx = sb.fetch_repo_active_scrum_context("/work/demo")
        assert "scr_m1" in ctx

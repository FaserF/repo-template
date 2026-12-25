"""Unit tests for opt-out repo-template scaffolding helper, CLI, and MCP tool."""

from __future__ import annotations

import json
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import config_store  # noqa: E402
import mcp_server  # noqa: E402
import repo_scaffold  # noqa: E402
import suite_cli  # noqa: E402


def test_repo_scaffold_enabled_by_default_and_opt_out() -> None:
    cfg = config_store.default_config()
    assert cfg["modules"]["repo_scaffold"]["enabled"] is True
    assert cfg["modules"]["repo_scaffold"]["template_repo"] == "FaserF/repo-template"

    plan = repo_scaffold.plan_scaffold("demo-service", repo_type="python", owner="example", visibility="private", cfg=cfg)
    assert plan["enabled"] is True
    assert "--template" in plan["commands"]["gh_template"]
    assert "FaserF/repo-template" in plan["commands"]["gh_template"]

    cfg["modules"]["repo_scaffold"]["enabled"] = False
    disabled = repo_scaffold.create_scaffold("demo-service", cfg=cfg)
    assert disabled["enabled"] is False
    assert disabled["executed"] is False


def test_repo_scaffold_dry_run_cli_and_mcp(capsys) -> None:
    rc = suite_cli.main(["scaffold", "plan", "my-tool", "--type", "ha-integration", "--visibility", "public"])
    assert rc == 0
    out = json.loads(capsys.readouterr().out)
    assert out["name"] == "my-tool"
    assert out["repo_type"] == "ha-integration"
    assert "--public" in out["commands"]["gh_template"]

    resp = mcp_server.handle_request(
        {
            "jsonrpc": "2.0",
            "id": 22,
            "method": "tools/call",
            "params": {"name": "suite_scaffold_repo", "arguments": {"name": "mcp-app", "repo_type": "web", "dry_run": True}},
        }
    )
    assert resp is not None
    assert resp["result"]["structuredContent"]["name"] == "mcp-app"
    assert resp["result"]["structuredContent"]["repo_type"] == "web"

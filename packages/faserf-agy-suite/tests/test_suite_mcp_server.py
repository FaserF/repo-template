"""Unit tests for faserf-agy-suite MCP server (SEP-1865), optimizer, and structure."""

from __future__ import annotations

import json
import re
import sys
from pathlib import Path

SUITE_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(SUITE_ROOT / "scripts"))

import mcp_server  # noqa: E402
import prompt_optimizer  # noqa: E402

ALLOWED_PLUGIN_KEYS = {
    "name",
    "displayName",
    "version",
    "description",
    "logo",
    "suggestedPrompts",
    "author",
    "homepage",
    "repository",
    "disabled",
    "extensions",
}


def test_plugin_json_valid_and_logo_exists() -> None:
    data = json.loads((SUITE_ROOT / "plugin.json").read_text(encoding="utf-8"))
    assert set(data.keys()) <= ALLOWED_PLUGIN_KEYS
    assert data["name"] == "faserf-agy-suite"
    assert (SUITE_ROOT / data["logo"]).is_file()
    assert data["homepage"].startswith("https://faserf.github.io/")
    assert len(data["suggestedPrompts"]) <= 3
    providers = data["extensions"]["com.google.antigravity"]["contextProviders"]
    assert {"suite", "fleet", "memory", "ssh", "omniroute", "fswarm"} <= set(providers.keys())
    assert re.match(r"^\d+\.\d+\.\d+(?:[-+][A-Za-z0-9.-]+)?$", data["version"])


def test_hooks_json_flat_schema_and_rules_no_frontmatter() -> None:
    hooks = json.loads((SUITE_ROOT / "hooks.json").read_text(encoding="utf-8"))
    assert "hooks" not in hooks
    for val in hooks.values():
        assert isinstance(val, dict)
    rules = (SUITE_ROOT / "rules" / "AGENTS.md").read_text(encoding="utf-8")
    assert not rules.startswith("---\n")


def test_mcp_server_initialize_resource_and_tools(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("AGY_SUITE_DATA_DIR", str(tmp_path))
    init = mcp_server.handle_request({"jsonrpc": "2.0", "id": 1, "method": "initialize"})
    assert init["result"]["serverInfo"]["name"] == "suite"

    res = mcp_server.handle_request(
        {"jsonrpc": "2.0", "id": 2, "method": "resources/read", "params": {"uri": mcp_server.APP_URI}}
    )
    contents = res["result"]["contents"]
    assert contents[0]["mimeType"] == "text/html;profile=mcp-app"
    assert "FaserF AGY Suite" in contents[0]["text"]

    tools = mcp_server.handle_request({"jsonrpc": "2.0", "id": 3, "method": "tools/list"})
    tool_map = {t["name"]: t for t in tools["result"]["tools"]}
    for tool_name in tool_map:
        full_name = f"mcp_faserf-agy-suite_suite_{tool_name}"
        assert len(full_name) <= 64, f"Tool name exceeds AGY 64-char limit: {full_name}"
        assert re.fullmatch(r"[a-zA-Z0-9_-]{1,64}", full_name)
    assert "suite_fswarm_selftest" in tool_map
    assert tool_map["open_suite_settings"]["title"] == "FaserF AGY Suite"
    assert {
        "open_suite_settings",
        "suite_get_config",
        "suite_mcphub_call",
        "suite_ssh_exec",
        "suite_fswarm_plan",
        "suite_fswarm_dispatch",
        "suite_fswarm_status",
        "suite_fleet_status",
    } <= set(tool_map.keys())
    entrypoints = tool_map["open_suite_settings"]["_meta"]["com.google.antigravity/ui"]["entrypoints"]
    assert any(ep.get("type") == "aux_pane" and ep.get("hideFloatingComposer") is True for ep in entrypoints)

    plan_res = mcp_server.handle_request(
        {
            "jsonrpc": "2.0",
            "id": 31,
            "method": "tools/call",
            "params": {"name": "suite_fswarm_plan", "arguments": {"goal": "Triage logs; Update HA integration"}},
        }
    )
    assert len(plan_res["result"]["structuredContent"]["tasks"]) == 2

    call = mcp_server.handle_request(
        {
            "jsonrpc": "2.0",
            "id": 4,
            "method": "tools/call",
            "params": {"name": "suite_set_relay_mode", "arguments": {"mode": "omniroute"}},
        }
    )
    assert call["result"]["structuredContent"]["config"]["modules"]["relay"]["mode"] == "omniroute"


def test_mcp_tools_have_no_empty_enum_values() -> None:
    def _walk(node: object, path_label: str) -> None:
        if isinstance(node, dict):
            if "enum" in node and isinstance(node["enum"], list):
                assert all(isinstance(v, str) and v != "" for v in node["enum"]), (
                    f"Empty enum value in {path_label}: {node['enum']}"
                )
            for key, val in node.items():
                _walk(val, f"{path_label}.{key}")
        elif isinstance(node, list):
            for idx, val in enumerate(node):
                _walk(val, f"{path_label}[{idx}]")

    res = mcp_server.handle_request({"jsonrpc": "2.0", "id": 99, "method": "tools/list"})
    for tool in res["result"]["tools"]:
        _walk(tool.get("inputSchema", {}), tool["name"])


def test_prompt_optimizer_passthrough_when_disabled_or_slash() -> None:
    cfg = {"modules": {"prompt_optimizer": {"enabled": False, "min_prompt_chars": 20}}, "services": {}}
    assert prompt_optimizer.optimize_prompt("hello world test prompt", cfg=cfg)["optimized"] is False
    cfg["modules"]["prompt_optimizer"]["enabled"] = True
    assert prompt_optimizer.optimize_prompt("/fleet status", cfg=cfg)["reason"] == "slash_command"


def test_no_private_domains_or_tailscale_ips() -> None:
    pat = re.compile(r"fabiseitz\.de|100\.64\.\d+\.\d+|GOCSPX-[A-Za-z0-9_-]+")
    hits = []
    for f in SUITE_ROOT.rglob("*"):
        if not f.is_file() or "__pycache__" in f.parts:
            continue
        if f.suffix in {".py", ".md", ".json", ".mjs", ".html", ".svg", ".txt"} and f.name != "test_suite_mcp_server.py":
            text = f.read_text(encoding="utf-8", errors="replace")
            if pat.search(text):
                hits.append(str(f.relative_to(SUITE_ROOT)))
    assert hits == [], f"Private values found in: {hits}"


def test_ui_html_csp_safe_and_line_limits() -> None:
    html = (SUITE_ROOT / "ui" / "settings.html").read_text(encoding="utf-8")
    assert not re.search(r'<script[^>]+src=["\']https?://|<link[^>]+href=["\']https?://|url\(\s*["\']?https?://|\bfetch\(', html, re.I)
    assert len(html.splitlines()) <= 500
    over = []
    for f in SUITE_ROOT.rglob("*"):
        if (
            not f.is_file()
            or "__pycache__" in f.parts
            or "skills.disabled" in f.parts
            or f.suffix not in {".py", ".mjs", ".md", ".html", ".json"}
        ):
            continue
        lines = len(f.read_text(encoding="utf-8", errors="replace").splitlines())
        if lines > 500:
            over.append((str(f.relative_to(SUITE_ROOT)), lines))
    assert over == [], f"Files over 500 lines: {over}"

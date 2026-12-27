"""Unit tests for faserf_ha_templates.launcher_mcp_client & launcher_smart_catalog."""

from __future__ import annotations

import json
from typing import Any

from faserf_ha_templates.launcher_mcp_client import LauncherMcpClient
from faserf_ha_templates.launcher_smart_catalog import (
    LAUNCHER_MCP_SYNONYMS,
    SMARTHOME_LAUNCHER_SERVER_META,
    SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS,
)


def test_direct_client_calls_unprefixed_tools() -> None:
    seen: list[dict[str, Any]] = []

    def fake_post(
        url: str, payload: dict[str, Any], **_kw: Any
    ) -> tuple[int, str, dict[str, str]]:
        seen.append({"url": url, "payload": payload})
        return (
            200,
            json.dumps(
                {
                    "jsonrpc": "2.0",
                    "result": {"content": [{"type": "text", "text": '{"ok": true, "output": "ok"}'}]},
                }
            ),
            {},
        )

    client = LauncherMcpClient("https://example.invalid/api/cevlon/mcp", http_post=fake_post)
    res = client.adb_command("Virtual Android", "getprop ro.product.model")
    assert res == {"ok": True, "output": "ok"}
    assert seen[0]["payload"]["params"]["name"] == "cevlon_adb_command"
    assert seen[0]["payload"]["params"]["arguments"] == {
        "device": "Virtual Android",
        "command": "getprop ro.product.model",
    }


def test_mcphub_client_wraps_and_prefixes_tools() -> None:
    seen: list[dict[str, Any]] = []

    def fake_post(
        _url: str, payload: dict[str, Any], **_kw: Any
    ) -> tuple[int, str, dict[str, str]]:
        seen.append(payload)
        return (
            200,
            'event: message\ndata: {"jsonrpc":"2.0","result":{"content":[{"type":"text","text":"{\\"ok\\": true}"}]}}\n\n',
            {},
        )

    client = LauncherMcpClient("https://example.invalid/mcp/$smart", token="t", http_post=fake_post)
    res = client.screenshot("Pixel 10 Pro", telegram_approved=True)
    assert res == {"ok": True}
    params = seen[0]["params"]
    assert params["name"] == "mcphub_call_tool"
    assert params["arguments"]["tool_name"] == "cevlon-cevlon_screenshot"
    assert params["arguments"]["arguments"]["telegram_approved"] is True


def test_smart_catalog_contains_adb_keywords() -> None:
    desc, tags = SMARTHOME_LAUNCHER_SERVER_META
    assert "adb" in desc.lower()
    assert "adb" in tags
    assert "cevlon:cevlon-cevlon_adb_command" in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS
    assert "cevlon:cevlon-cevlon_screenshot" in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS
    assert "cevlon:cevlon-cevlon_ui_tree" in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS
    assert "cevlon:cevlon-cevlon_phone_sms" in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS
    assert "cevlon:cevlon-cevlon_wait_for_node" in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS
    assert "cevlon:cevlon-cevlon_rag_search" in SMARTHOME_LAUNCHER_TOOL_ENRICHMENTS
    assert LAUNCHER_MCP_SYNONYMS["adb"] == ["cevlon"]
    assert LAUNCHER_MCP_SYNONYMS["jarvis"] == ["cevlon"]
    assert LAUNCHER_MCP_SYNONYMS["hermes"] == ["cevlon"]

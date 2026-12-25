"""Unit tests for faserf_ha_templates MCP server base helpers."""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
for _pkg in ("faserf-update-core", "faserf-ha-templates"):
    _src = str(ROOT / "packages" / _pkg / "src")
    if _src not in sys.path:
        sys.path.insert(0, _src)

from faserf_ha_templates.mcp_server_base import (  # noqa: E402
    CONF_MCP_ALLOW_TRADING,
    CONF_MCP_API_TOKEN,
    CONF_MCP_ENABLED,
    CONF_MCP_READ_ONLY,
    HaMcpConfig,
    async_register_ha_mcp_view,
    build_mcp_options_schema,
    ensure_ha_mcp_token,
)
from faserf_update_core.mcp_core import McpServerCore  # noqa: E402


def test_ensure_ha_mcp_token_and_schema() -> None:
    opts = {CONF_MCP_ENABLED: False, CONF_MCP_API_TOKEN: ""}
    assert ensure_ha_mcp_token(opts) == ""
    opts[CONF_MCP_ENABLED] = True
    tok = ensure_ha_mcp_token(opts)
    assert len(tok) >= 32
    assert ensure_ha_mcp_token(opts) == tok

    pytest.importorskip("voluptuous")
    schema = build_mcp_options_schema(opts, include_trading_toggle=True)
    keys = {str(k) for k in schema}
    assert {
        CONF_MCP_ENABLED,
        CONF_MCP_API_TOKEN,
        CONF_MCP_READ_ONLY,
        CONF_MCP_ALLOW_TRADING,
    } <= keys


@pytest.mark.asyncio
async def test_register_ha_mcp_view_idempotent() -> None:
    pytest.importorskip("aiohttp")
    pytest.importorskip("homeassistant.components.http")

    registered_views: list[object] = []

    class FakeHttp:
        def register_view(self, view: object) -> None:
            registered_views.append(view)

    class FakeHass:
        def __init__(self) -> None:
            self.data: dict[str, object] = {}
            self.http = FakeHttp()

    core = McpServerCore("fake-ha", "1.0.0")
    hass = FakeHass()
    async_register_ha_mcp_view(
        hass, "fake_dom", core, lambda: HaMcpConfig(False, "", False)
    )
    async_register_ha_mcp_view(
        hass, "fake_dom", core, lambda: HaMcpConfig(True, "tok", False)
    )
    assert len(registered_views) == 1
    assert registered_views[0].url == "/api/fake_dom/mcp"  # type: ignore[attr-defined]
    assert registered_views[0].requires_auth is False  # type: ignore[attr-defined]

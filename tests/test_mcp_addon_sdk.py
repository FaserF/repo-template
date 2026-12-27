"""Unit tests for faserf_addon_sdk MCP Streamable HTTP core and FastAPI router."""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
for _pkg in ("faserf-update-core", "faserf-addon-sdk"):
    _src = str(ROOT / "packages" / _pkg / "src")
    if _src not in sys.path:
        sys.path.insert(0, _src)

from faserf_addon_sdk.mcp_server import (  # noqa: E402
    build_fastapi_mcp_router,
    ensure_mcp_token,
)
from faserf_update_core.mcp_core import (  # noqa: E402
    MCP_PROTOCOL_VERSION,
    McpServerConfig,
    McpServerCore,
    extract_token,
    redact_secrets,
    verify_token,
)


def _make_core() -> McpServerCore:
    core = McpServerCore("test-addon", "1.0.0", instructions="Test MCP server")

    @core.tool("echo", "Echo input text", {"type": "object"}, read_only=True)
    async def _echo(args: dict) -> dict:
        return {"echo": args.get("text", "")}

    @core.tool("mutate", "Mutate state", {"type": "object"}, read_only=False)
    def _mutate(args: dict) -> dict:
        return {"changed": True, "val": args.get("val")}

    @core.tool("boom", "Raise error with secret", {"type": "object"}, read_only=True)
    async def _boom(_args: dict) -> dict:
        raise RuntimeError("failed with token=supersecrettoken12345")

    return core


def test_token_helpers_and_persistence(tmp_path: Path) -> None:
    assert verify_token("abc", "abc") is True
    assert verify_token("abc", "def") is False
    assert verify_token("", "abc") is False
    assert extract_token({"Authorization": "Bearer tok123"}) == "tok123"
    assert extract_token({"authorization": "Token tok456"}) == "tok456"
    assert extract_token({}, {"token": "qtok789"}) == "qtok789"
    assert "supersecret" not in redact_secrets("api_key=supersecretvalue12345")

    generated = ensure_mcp_token(tmp_path, "")
    assert len(generated) >= 32
    assert ensure_mcp_token(tmp_path, "") == generated
    assert ensure_mcp_token(tmp_path, "explicit-token") == "explicit-token"


@pytest.mark.asyncio
async def test_core_jsonrpc_protocol_and_readonly() -> None:
    core = _make_core()

    init = await core.handle_jsonrpc(
        {"jsonrpc": "2.0", "id": 1, "method": "initialize"}
    )
    assert isinstance(init, dict)
    assert init["result"]["protocolVersion"] == MCP_PROTOCOL_VERSION
    assert init["result"]["serverInfo"]["name"] == "test-addon"

    notif = await core.handle_jsonrpc(
        {"jsonrpc": "2.0", "method": "notifications/initialized"}
    )
    assert notif is None

    ping = await core.handle_jsonrpc({"jsonrpc": "2.0", "id": 2, "method": "ping"})
    assert isinstance(ping, dict) and ping["result"] == {}

    listed_all = await core.handle_jsonrpc(
        {"jsonrpc": "2.0", "id": 3, "method": "tools/list"}
    )
    assert len(listed_all["result"]["tools"]) == 3  # type: ignore[index]

    listed_ro = await core.handle_jsonrpc(
        {"jsonrpc": "2.0", "id": 4, "method": "tools/list"}, read_only=True
    )
    assert [t["name"] for t in listed_ro["result"]["tools"]] == ["echo", "boom"]  # type: ignore[index]

    call_ok = await core.handle_jsonrpc(
        {
            "jsonrpc": "2.0",
            "id": 5,
            "method": "tools/call",
            "params": {"name": "echo", "arguments": {"text": "hi"}},
        }
    )
    assert call_ok["result"]["isError"] is False  # type: ignore[index]
    assert '"echo": "hi"' in call_ok["result"]["content"][0]["text"]  # type: ignore[index]

    call_ro_block = await core.handle_jsonrpc(
        {
            "jsonrpc": "2.0",
            "id": 6,
            "method": "tools/call",
            "params": {"name": "mutate", "arguments": {"val": 1}},
        },
        read_only=True,
    )
    assert call_ro_block["result"]["isError"] is True  # type: ignore[index]
    assert "read_only_mode" in call_ro_block["result"]["content"][0]["text"]  # type: ignore[index]

    call_err = await core.handle_jsonrpc(
        {
            "jsonrpc": "2.0",
            "id": 7,
            "method": "tools/call",
            "params": {"name": "boom", "arguments": {}},
        }
    )
    assert call_err["result"]["isError"] is True  # type: ignore[index]
    assert "supersecrettoken12345" not in call_err["result"]["content"][0]["text"]  # type: ignore[index]

    batch = await core.handle_jsonrpc(
        [
            {"jsonrpc": "2.0", "id": 10, "method": "ping"},
            {"jsonrpc": "2.0", "method": "notifications/initialized"},
            {
                "jsonrpc": "2.0",
                "id": 11,
                "method": "tools/call",
                "params": {"name": "mutate", "arguments": {"val": 7}},
            },
        ]
    )
    assert isinstance(batch, list) and len(batch) == 2


def test_fastapi_router_auth_and_opt_in() -> None:
    pytest.importorskip("fastapi")
    pytest.importorskip("httpx")
    from fastapi import FastAPI
    from fastapi.testclient import TestClient

    state = {"enabled": False, "token": "secret-tok", "read_only": False}
    app = FastAPI()
    app.include_router(
        build_fastapi_mcp_router(
            _make_core(),
            lambda: McpServerConfig(
                enabled=bool(state["enabled"]),
                api_token=str(state["token"]),
                read_only=bool(state["read_only"]),
            ),
        )
    )
    client = TestClient(app)

    # Disabled -> 404
    assert (
        client.post(
            "/api/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "ping"}
        ).status_code
        == 404
    )

    # Enabled, missing/bad token -> 401
    state["enabled"] = True
    assert (
        client.post(
            "/api/mcp", json={"jsonrpc": "2.0", "id": 1, "method": "ping"}
        ).status_code
        == 401
    )
    assert (
        client.post(
            "/api/mcp?token=wrong",
            json={"jsonrpc": "2.0", "id": 1, "method": "ping"},
        ).status_code
        == 401
    )

    # Bearer header -> 200
    r = client.post(
        "/api/mcp",
        headers={"Authorization": "Bearer secret-tok"},
        json={"jsonrpc": "2.0", "id": 1, "method": "tools/list"},
    )
    assert r.status_code == 200
    assert "Mcp-Session-Id" in r.headers
    assert len(r.json()["result"]["tools"]) == 3

    # Query token -> 200
    r2 = client.post(
        "/api/mcp?token=secret-tok",
        json={"jsonrpc": "2.0", "id": 2, "method": "ping"},
    )
    assert r2.status_code == 200

    # Notification -> 202
    r3 = client.post(
        "/api/mcp",
        headers={"Authorization": "Bearer secret-tok"},
        json={"jsonrpc": "2.0", "method": "notifications/initialized"},
    )
    assert r3.status_code == 202

    # GET -> 405, DELETE -> 204
    assert (
        client.get(
            "/api/mcp", headers={"Authorization": "Bearer secret-tok"}
        ).status_code
        == 405
    )
    assert (
        client.delete(
            "/api/mcp", headers={"Authorization": "Bearer secret-tok"}
        ).status_code
        == 204
    )


def test_mcp_server_disallows_future_annotations() -> None:
    """PEP 563 stringifies Request in nested FastAPI route closures, causing HTTP 422."""
    mcp_server_path = (
        ROOT / "packages" / "faserf-addon-sdk" / "src" / "faserf_addon_sdk" / "mcp_server.py"
    )
    source = mcp_server_path.read_text(encoding="utf-8")
    assert "from __future__ import annotations" not in source


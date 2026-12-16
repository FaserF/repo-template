"""Unit tests for templates/ha-integration/addon_client_base.py and templates/ha-addon/addon_auth.py."""

from __future__ import annotations

import importlib.util
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]


def _load_module(rel_path: str, name: str):
    spec = importlib.util.spec_from_file_location(name, ROOT / rel_path)
    assert spec and spec.loader
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


def test_addon_auth_session_and_ingress() -> None:
    auth_mod = _load_module("templates/ha-addon/addon_auth.py", "addon_auth")
    cfg = auth_mod.AddonAuthConfig(
        oidc_enabled=True,
        oidc_force_sso=False,
        local_admin_password="secret-password",
    )
    mgr = auth_mod.AddonAuthManager(cfg)

    assert mgr.is_ingress_peer("172.30.32.2")
    assert not mgr.is_auth_required("172.30.32.2", has_ingress_header=True)
    assert mgr.is_auth_required("100.64.0.3")

    token = mgr.sign_session("fabian@example.com")
    claims = mgr.verify_session(token)
    assert claims is not None
    assert claims["sub"] == "fabian@example.com"
    assert mgr.verify_session(token + "tamper") is None

    assert mgr.verify_local_password("secret-password")
    assert not mgr.verify_local_password("wrong")


@pytest.mark.asyncio
async def test_addon_client_base_headers_and_url() -> None:
    client_mod = _load_module("templates/ha-integration/addon_client_base.py", "addon_client_base")
    client = client_mod.AddonHttpClient("http://localhost:7681/", api_token="tok123")
    assert client.build_url("api/health") == "http://localhost:7681/api/health"
    headers = client._build_headers({"X-Custom": "1"})
    assert headers["Authorization"] == "Bearer tok123"
    assert headers["X-Auth-Token"] == "tok123"
    assert headers["X-Custom"] == "1"
    await client.close()


def test_discovery_mcp_and_terminal_bridge() -> None:
    disc_mod = _load_module("templates/ha-addon/ha_addon_discovery.py", "ha_addon_discovery")
    term_mod = _load_module("templates/ha-addon/terminal_bridge.py", "terminal_bridge")
    cf_mod = _load_module("templates/ha-integration/config_flow_base.py", "config_flow_base")

    companions = {
        "mcphub": {"host": "mcphub", "port": 3000, "api_key": "k1"},
        "paseo": {"host": "local-paseo", "port": 6767, "api_key": "k2"},
        "terminal_ssh": {"host": "core-ssh", "port": 7681, "slug": "core_ssh"},
        "terminal_vscode": {"host": "a0d7b954-vscode", "port": 8080, "slug": "a0d7b954_vscode"},
    }
    mcp = disc_mod.build_mcp_config(
        companions,
        {"mcpServers": {"custom": {"type": "http", "url": "http://x"}}},
        ha_mcp_url="http://supervisor/core/mcp_server/sse",
        ha_mcp_token="ha-tok",
    )
    assert set(mcp["mcpServers"].keys()) == {"custom", "mcphub", "paseo", "home-assistant"}
    assert mcp["mcpServers"]["mcphub"]["headers"]["Authorization"] == "Bearer k1"

    bridge = term_mod.TerminalBridge(companions)
    targets = bridge.discover_targets()
    assert [t.kind for t in targets] == ["paseo", "ssh", "vscode"]
    assert bridge.select_primary().kind == "paseo"

    assert cf_mod.normalize_hassio_discovery({"config": {"host": "wa", "port": 8066}}) == {
        "host": "wa",
        "port": 8066,
    }
    assert cf_mod.is_hassio_environment(None) is False


def test_google_auth_base(tmp_path: Path) -> None:
    gauth = _load_module("templates/ha-integration/google_auth_base.py", "google_auth_base")
    key = "0x" + ("AB" * 32)
    assert gauth.normalize_hex_key(key) == "ab" * 32
    assert gauth.normalize_hex_key("not-hex") is None

    target = tmp_path / "Auth" / "secrets.json"
    gauth.atomic_write_json(target, {"aas_token": "aas_et/test"})
    assert target.is_file()
    assert '"aas_token": "aas_et/test"' in target.read_text(encoding="utf-8")

"""Unit tests for faserf_ha_templates and faserf_addon_sdk auth/discovery helpers."""

from __future__ import annotations

import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
for _pkg in ("faserf-update-core", "faserf-addon-sdk", "faserf-ha-templates"):
    _src = str(ROOT / "packages" / _pkg / "src")
    if _src not in sys.path:
        sys.path.insert(0, _src)


def test_addon_auth_session_and_ingress() -> None:
    from faserf_addon_sdk import addon_auth as auth_mod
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


def test_addon_auth_pkce_and_allowlists() -> None:
    from faserf_addon_sdk import addon_auth as auth_mod
    cfg = auth_mod.AddonAuthConfig(
        oidc_enabled=True,
        oidc_force_sso=True,
        oidc_issuer_url="https://ha.example.com/oidc",
        oidc_client_id="cid1",
        oidc_redirect_uri="https://music.example.com/callback",
        oidc_allowed_emails=("fabian@example.com",),
        oidc_allowed_groups=("owner", "admin"),
    )
    mgr = auth_mod.AddonAuthManager(cfg)
    summary = mgr.oidc_config_summary()
    assert summary["enabled"] is True
    assert summary["force_sso"] is True

    state, nonce = mgr.create_oidc_state(redirect_after="/home")
    url = mgr.build_authorize_url("https://ha.example.com/oidc/authorize", state, nonce)
    assert "code_challenge=" in url
    assert "code_challenge_method=S256" in url
    assert "groups" in url

    assert mgr.is_claims_allowed({"email": "fabian@example.com", "groups": ["owner"]})
    assert mgr.is_claims_allowed(
        {"emails": ["fabian@example.com"], "groups": ["admin"]}
    )
    assert not mgr.is_claims_allowed(
        {"email": "other@example.com", "groups": ["owner"]}
    )
    assert not mgr.is_claims_allowed(
        {"email": "fabian@example.com", "groups": ["user"]}
    )

    env = auth_mod.SupervisorOidcAutoConfigurator.build_oauth2_proxy_env(
        {"oidc_issuer_url": "https://ha.example.com/oidc", "oidc_client_id": "cid1"},
        redis_connection_url="redis://127.0.0.1:6380",
        allowed_groups=["owner", "admin"],
    )
    assert env["OAUTH2_PROXY_SESSION_STORE_TYPE"] == "redis"
    assert env["OAUTH2_PROXY_COOKIE_NAME"] == "_jarvis_sso"
    assert env["OAUTH2_PROXY_ALLOWED_GROUPS"] == "owner,admin"


@pytest.mark.asyncio
async def test_addon_client_base_headers_and_url() -> None:
    from faserf_ha_templates import addon_client_base as client_mod
    client = client_mod.AddonHttpClient("http://localhost:7681/", api_token="tok123")
    assert client.build_url("api/health") == "http://localhost:7681/api/health"
    headers = client._build_headers({"X-Custom": "1"})
    assert headers["Authorization"] == "Bearer tok123"
    assert headers["X-Auth-Token"] == "tok123"
    assert headers["X-Custom"] == "1"
    await client.close()


def test_discovery_mcp_and_terminal_bridge() -> None:
    from faserf_addon_sdk import ha_addon_discovery as disc_mod
    from faserf_addon_sdk import terminal_bridge as term_mod
    from faserf_ha_templates import config_flow_base as cf_mod

    companions = {
        "mcphub": {"host": "mcphub", "port": 3000, "api_key": "k1"},
        "paseo": {"host": "local-paseo", "port": 6767, "api_key": "k2"},
        "terminal_ssh": {"host": "core-ssh", "port": 7681, "slug": "core_ssh"},
        "terminal_vscode": {
            "host": "a0d7b954-vscode",
            "port": 8080,
            "slug": "a0d7b954_vscode",
        },
    }
    mcp = disc_mod.build_mcp_config(
        companions,
        {"mcpServers": {"custom": {"type": "http", "url": "http://x"}}},
        ha_mcp_url="http://supervisor/core/mcp_server/sse",
        ha_mcp_token="ha-tok",
    )
    assert set(mcp["mcpServers"].keys()) == {
        "custom",
        "mcphub",
        "paseo",
        "home-assistant",
    }
    assert mcp["mcpServers"]["mcphub"]["headers"]["Authorization"] == "Bearer k1"

    bridge = term_mod.TerminalBridge(companions)
    targets = bridge.discover_targets()
    assert [t.kind for t in targets] == ["paseo", "ssh", "vscode"]
    assert bridge.select_primary().kind == "paseo"

    assert cf_mod.normalize_hassio_discovery(
        {"config": {"host": "wa", "port": 8066}}
    ) == {
        "host": "wa",
        "port": 8066,
    }
    assert cf_mod.is_hassio_environment(None) is False


def test_google_auth_base(tmp_path: Path) -> None:
    from faserf_ha_templates import google_auth_base as gauth
    key = "0x" + ("AB" * 32)
    assert gauth.normalize_hex_key(key) == "ab" * 32
    assert gauth.normalize_hex_key("not-hex") is None

    target = tmp_path / "Auth" / "secrets.json"
    gauth.atomic_write_json(target, {"aas_token": "aas_et/test"})
    assert target.is_file()
    assert '"aas_token": "aas_et/test"' in target.read_text(encoding="utf-8")

"""Unit tests for faserf_ha_templates.standalone_pwa."""

from __future__ import annotations

import asyncio
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock, patch

from faserf_ha_templates import standalone_pwa as sp


def _make_config(
    tmp_path: Path,
    auth_mode: str = sp.PWA_AUTH_INGRESS_ONLY,
    groups: tuple[str, ...] = ("owner", "admin"),
) -> sp.StandalonePwaConfig:
    return sp.StandalonePwaConfig(
        domain="finance_hub",
        title="Finance Hub",
        short_name="Finance",
        element="finance-hub-panel",
        static_pwa_dir=tmp_path,
        entry_js="finance-hub-pwa.js",
        ws_prefix="finance_hub/",
        icon_192_url="/api/finance_hub/static/brand/icon-192.png",
        icon_512_url="/api/finance_hub/static/brand/icon-512.png",
        get_auth_mode=lambda _hass: auth_mode,
        get_allowed_groups=lambda _hass: groups,
    )


def _make_request(
    headers: dict[str, str] | None = None, hass_user: object | None = None
) -> MagicMock:
    req = MagicMock()
    req.headers = headers or {}
    req.get = lambda key, default=None: hass_user if key == "hass_user" else default
    return req


def test_normalize_pwa_auth_mode_defaults_safely() -> None:
    assert sp.normalize_pwa_auth_mode(None) == sp.PWA_AUTH_INGRESS_ONLY
    assert sp.normalize_pwa_auth_mode("unknown") == sp.PWA_AUTH_INGRESS_ONLY
    assert sp.normalize_pwa_auth_mode("OIDC") == sp.PWA_AUTH_OIDC
    assert sp.normalize_pwa_auth_mode("none") == sp.PWA_AUTH_NONE
    assert sp.normalize_pwa_auth_mode("ingress_only") == sp.PWA_AUTH_INGRESS_ONLY


def test_auth_ingress_only_blocks_anonymous(tmp_path: Path) -> None:
    hass = SimpleNamespace(
        data={},
        auth=None,
        config=SimpleNamespace(external_url="https://ha.fabiseitz.de"),
    )
    cfg = _make_config(tmp_path, sp.PWA_AUTH_INGRESS_ONLY)
    ok, ctx, reason = asyncio.run(
        sp.async_authenticate_pwa_request(hass, _make_request(), cfg)
    )
    assert ok is False
    assert ctx is None
    assert reason == "ingress_only"


def test_auth_allows_ha_session_user_in_all_modes(tmp_path: Path) -> None:
    user = SimpleNamespace(id="u1", name="Fabian", is_admin=True, is_owner=True)
    hass = SimpleNamespace(
        data={},
        auth=None,
        config=SimpleNamespace(external_url="https://ha.fabiseitz.de"),
    )
    cfg = _make_config(tmp_path, sp.PWA_AUTH_INGRESS_ONLY)
    ok, ctx, reason = asyncio.run(
        sp.async_authenticate_pwa_request(hass, _make_request(hass_user=user), cfg)
    )
    assert ok is True
    assert ctx is not None and ctx["user"] is user
    assert reason == sp.PWA_AUTH_INGRESS_ONLY


def test_auth_none_allows_anonymous(tmp_path: Path) -> None:
    admin = SimpleNamespace(
        id="u1", name="Admin", is_active=True, is_owner=True, is_admin=True
    )
    auth = SimpleNamespace(async_get_users=AsyncMock(return_value=[admin]))
    hass = SimpleNamespace(
        data={},
        auth=auth,
        config=SimpleNamespace(external_url="https://ha.fabiseitz.de"),
    )
    cfg = _make_config(tmp_path, sp.PWA_AUTH_NONE)
    ok, ctx, reason = asyncio.run(
        sp.async_authenticate_pwa_request(hass, _make_request(), cfg)
    )
    assert ok is True
    assert ctx is not None and ctx["user"] is admin
    assert reason == sp.PWA_AUTH_NONE


def test_auth_oidc_missing_and_invalid_token(tmp_path: Path) -> None:
    hass = SimpleNamespace(
        data={},
        auth=None,
        config=SimpleNamespace(external_url="https://ha.fabiseitz.de"),
    )
    cfg = _make_config(tmp_path, sp.PWA_AUTH_OIDC)
    ok, _ctx, reason = asyncio.run(
        sp.async_authenticate_pwa_request(hass, _make_request(), cfg)
    )
    assert ok is False
    assert reason == "missing_oidc_token"

    with patch.object(sp, "_validate_oidc_claims", return_value=None):
        ok, _ctx, reason = asyncio.run(
            sp.async_authenticate_pwa_request(
                hass, _make_request({"X-OIDC-Access-Token": "bad"}), cfg
            )
        )
    assert ok is False
    assert reason == "invalid_oidc_token"


def test_auth_oidc_group_gating(tmp_path: Path) -> None:
    user = SimpleNamespace(id="u2", name="Guest", is_admin=False, is_owner=False)
    auth = SimpleNamespace(async_get_user=AsyncMock(return_value=user))
    hass = SimpleNamespace(
        data={},
        auth=auth,
        config=SimpleNamespace(external_url="https://ha.fabiseitz.de"),
    )
    cfg = _make_config(tmp_path, sp.PWA_AUTH_OIDC, groups=("owner", "admin"))

    with patch.object(
        sp, "_validate_oidc_claims", return_value={"sub": "u2", "groups": ["user"]}
    ):
        ok, _ctx, reason = asyncio.run(
            sp.async_authenticate_pwa_request(
                hass, _make_request({"X-OIDC-Access-Token": "jwt"}), cfg
            )
        )
    assert ok is False
    assert reason == "forbidden_group"

    with patch.object(
        sp, "_validate_oidc_claims", return_value={"sub": "u2", "groups": ["admin"]}
    ):
        ok, ctx, reason = asyncio.run(
            sp.async_authenticate_pwa_request(
                hass, _make_request({"X-OIDC-Access-Token": "jwt"}), cfg
            )
        )
    assert ok is True
    assert ctx is not None and ctx["user"] is user
    assert reason == sp.PWA_AUTH_OIDC


def test_build_shell_html_contains_standalone_element_and_manifest(
    tmp_path: Path,
) -> None:
    cfg = _make_config(tmp_path, sp.PWA_AUTH_OIDC)
    rendered = sp._build_shell_html(cfg, "abc123")
    assert "<finance-hub-panel standalone></finance-hub-panel>" in rendered
    assert 'rel="manifest" href="manifest.webmanifest"' in rendered
    assert "/api/finance_hub/static/pwa/finance-hub-pwa.js?v=abc123" in rendered

"""Unit tests for faserf_addon_sdk multi-provider OIDC client in repo-template."""

from __future__ import annotations

import json
import sys
import time
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, patch
from urllib.parse import parse_qs, urlparse

import jwt
import pytest
from cryptography.hazmat.primitives import serialization
from cryptography.hazmat.primitives.asymmetric import rsa

REPO_ROOT = Path(__file__).resolve().parents[1]
UPDATE_CORE_SRC = str(REPO_ROOT / "packages" / "faserf-update-core" / "src")
SDK_SRC = str(REPO_ROOT / "packages" / "faserf-addon-sdk" / "src")
for _p in (UPDATE_CORE_SRC, SDK_SRC):
    if _p not in sys.path:
        sys.path.insert(0, _p)

from faserf_addon_sdk.addon_oidc import (  # noqa: E402
    MultiProviderOidcClient,
    OidcProviderSpec,
    resolve_request_origin,
    validate_authorize_url,
)


def _rsa_pair(kid: str = "k1") -> tuple[bytes, dict[str, object]]:
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = key.private_bytes(
        encoding=serialization.Encoding.PEM,
        format=serialization.PrivateFormat.PKCS8,
        encryption_algorithm=serialization.NoEncryption(),
    )
    jwk = json.loads(jwt.algorithms.RSAAlgorithm.to_jwk(key.public_key()))
    jwk.update({"kid": kid, "use": "sig", "alg": "RS256"})
    return pem, {"keys": [jwk]}


def test_resolve_request_origin_prefers_forwarded_headers() -> None:
    origin = resolve_request_origin(
        {
            "X-Forwarded-Proto": "https, http",
            "X-Forwarded-Host": "app.example.test",
            "Host": "internal:8000",
        },
        "http://localhost:8000/",
    )
    assert origin == "https://app.example.test"


@pytest.mark.asyncio
async def test_multi_provider_pkce_roundtrip() -> None:
    pem, jwks = _rsa_pair()
    client = MultiProviderOidcClient(
        state_secret="unit-test-secret",
        providers={
            "telegram": OidcProviderSpec(
                provider_id="telegram",
                display_name="Telegram SSO",
                issuer_url="https://oauth.telegram.org",
                client_id="tg-client",
                client_secret="tg-secret",
                enabled=True,
            ),
            "ha": OidcProviderSpec(
                provider_id="ha",
                display_name="Home Assistant SSO",
                issuer_url="https://ha.example.test/oidc",
                client_id="ha-client",
                client_secret="ha-secret",
                enabled=True,
            ),
        },
    )
    assert [p.provider_id for p in client.configured_providers()] == ["telegram", "ha"]

    disco = {
        "issuer": "https://oauth.telegram.org",
        "authorization_endpoint": "https://oauth.telegram.org/auth",
        "token_endpoint": "https://oauth.telegram.org/token",
        "jwks_uri": "https://oauth.telegram.org/.well-known/jwks.json",
    }
    with (
        patch.object(client, "get_discovery", AsyncMock(return_value=disco)),
        patch.object(client, "get_jwks", AsyncMock(return_value=jwks)),
    ):
        auth_url = await client.build_authorize_url(
            "telegram", "https://app.example.test/api/v1/auth/oidc/telegram/callback"
        )
        qs = parse_qs(urlparse(auth_url).query)
        assert qs["code_challenge_method"] == ["S256"]
        state = qs["state"][0]
        assert len(state) <= 64
        assert validate_authorize_url(auth_url) == []
        assert (
            validate_authorize_url(
                f"https://oauth.telegram.org/auth?state={'x' * 120}&nonce=n&code_challenge=c&code_challenge_method=S256&redirect_uri=https://app.example.test/cb"
            )
            != []
        )
        _, state_data = client._pending_states[state]
        assert state_data["p"] == "telegram"

        id_token = jwt.encode(
            {
                "iss": "https://oauth.telegram.org",
                "aud": "tg-client",
                "sub": "tg-sub-1",
                "id": 123456,
                "preferred_username": "demo",
                "nonce": state_data["n"],
                "iat": int(time.time()),
                "exp": int(time.time()) + 300,
            },
            pem,
            algorithm="RS256",
            headers={"kid": "k1"},
        )
        mock_post = AsyncMock(
            return_value=SimpleNamespace(
                raise_for_status=lambda: None,
                json=lambda: {"id_token": id_token},
            )
        )
        with patch("httpx.AsyncClient.post", mock_post):
            provider_id, claims = await client.exchange_code(
                "code-123", state, expected_provider="telegram"
            )
        assert provider_id == "telegram"
        assert claims["id"] == 123456

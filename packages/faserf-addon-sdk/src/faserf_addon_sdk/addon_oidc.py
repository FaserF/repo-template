"""Home Assistant Supervisor OIDC auto-configuration and multi-provider PKCE client."""

from __future__ import annotations

import base64
import hashlib
import json
import logging
import os
import secrets
import time
from collections.abc import Mapping
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import parse_qs, urlencode, urlparse

import aiohttp

from .addon_auth_tokens import load_addon_options

_LOGGER = logging.getLogger(__name__)
_DEFAULT_TTL_SEC = 3600.0
_ALLOWED_ALGS = ("RS256", "ES256", "RS384", "RS512", "ES384", "ES512", "EdDSA")

__all__ = [
    "MultiProviderOidcClient",
    "OidcProviderSpec",
    "SupervisorOidcAutoConfigurator",
    "resolve_request_origin",
    "validate_authorize_url",
]


@dataclass(frozen=True, slots=True)
class OidcProviderSpec:
    """Configuration for a single OIDC identity provider."""

    provider_id: str
    display_name: str
    issuer_url: str
    client_id: str
    client_secret: str = ""
    scopes: str = "openid profile"
    redirect_uri: str = ""
    enabled: bool = False
    allowed_algs: tuple[str, ...] = _ALLOWED_ALGS

    @property
    def canonical_issuer(self) -> str:
        return self.issuer_url.strip().rstrip("/")

    @property
    def is_configured(self) -> bool:
        return bool(self.enabled and self.canonical_issuer and self.client_id.strip())


def resolve_request_origin(headers: Mapping[str, str], base_url: str) -> str:
    """Resolve the external origin from reverse-proxy forwarded headers."""
    lower = {k.lower(): v for k, v in headers.items()}
    proto = lower.get("x-forwarded-proto", "").split(",", 1)[0].strip()
    host = (
        lower.get("x-forwarded-host", "").split(",", 1)[0].strip()
        or lower.get("host", "").split(",", 1)[0].strip()
    )
    if proto and host:
        return f"{proto}://{host}".rstrip("/")
    return base_url.rstrip("/")


def validate_authorize_url(url: str, *, max_state_len: int = 64) -> list[str]:
    """Validate an OIDC authorization URL against PKCE, nonce, HTTPS, and Telegram state-length rules."""
    parsed = urlparse(url)
    qs = parse_qs(parsed.query)
    issues: list[str] = []

    if parsed.scheme != "https":
        issues.append(f"Authorize URL must use https (got '{parsed.scheme}')")

    state = (qs.get("state") or [""])[0]
    if not state:
        issues.append("Missing required 'state' parameter")
    elif len(state) > max_state_len:
        issues.append(
            f"OIDC 'state' length {len(state)} exceeds max {max_state_len} chars (rejected by Telegram OIDC)"
        )

    if not (qs.get("nonce") or [""])[0]:
        issues.append("Missing required 'nonce' parameter")

    method = (qs.get("code_challenge_method") or [""])[0]
    challenge = (qs.get("code_challenge") or [""])[0]
    if method != "S256" or not challenge:
        issues.append(
            "PKCE S256 'code_challenge' and 'code_challenge_method=S256' are required"
        )

    redirect_uri = (qs.get("redirect_uri") or [""])[0]
    if redirect_uri:
        r_parsed = urlparse(redirect_uri)
        is_local = (r_parsed.hostname or "").lower() in ("localhost", "127.0.0.1")
        if r_parsed.scheme != "https" and not is_local:
            issues.append(
                f"Non-local redirect_uri must use https (got '{redirect_uri}')"
            )

    return issues


class MultiProviderOidcClient:
    """Async OIDC client supporting multiple providers (e.g. ``telegram`` and ``ha``)."""

    def __init__(
        self,
        state_secret: str,
        providers: Mapping[str, OidcProviderSpec],
        *,
        cache_ttl_sec: float = _DEFAULT_TTL_SEC,
        state_ttl_sec: int = 600,
    ) -> None:
        self._state_secret = state_secret
        self._providers: dict[str, OidcProviderSpec] = dict(providers)
        self._cache_ttl_sec = cache_ttl_sec
        self._state_ttl_sec = state_ttl_sec
        self._discovery_cache: dict[str, tuple[float, dict[str, Any]]] = {}
        self._jwks_cache: dict[str, tuple[float, dict[str, Any]]] = {}
        self._pending_states: dict[str, tuple[float, dict[str, Any]]] = {}

    def get_provider(self, provider_id: str) -> OidcProviderSpec:
        spec = self._providers.get(provider_id)
        if spec is None:
            raise KeyError(f"Unknown OIDC provider: {provider_id}")
        return spec

    def configured_providers(self) -> list[OidcProviderSpec]:
        return [p for p in self._providers.values() if p.is_configured]

    def clear_caches(self) -> None:
        self._discovery_cache.clear()
        self._jwks_cache.clear()

    async def get_discovery(
        self, provider_id: str, *, force_refresh: bool = False
    ) -> dict[str, Any]:
        import httpx

        spec = self.get_provider(provider_id)
        issuer = spec.canonical_issuer
        if not issuer:
            raise ValueError(f"OIDC issuer URL is empty for provider '{provider_id}'")
        now = time.time()
        cached = self._discovery_cache.get(issuer)
        if cached and not force_refresh and (now - cached[0]) < self._cache_ttl_sec:
            return cached[1]
        url = f"{issuer}/.well-known/openid-configuration"
        async with httpx.AsyncClient(timeout=10.0, follow_redirects=True) as client:
            resp = await client.get(url, headers={"Accept": "application/json"})
            resp.raise_for_status()
            doc: dict[str, Any] = resp.json()
        for field in ("authorization_endpoint", "token_endpoint", "jwks_uri", "issuer"):
            if not doc.get(field):
                raise ValueError(f"OIDC discovery missing required field '{field}'")
        self._discovery_cache[issuer] = (now, doc)
        return doc

    async def get_jwks(
        self, jwks_uri: str, *, force_refresh: bool = False
    ) -> dict[str, Any]:
        import httpx

        now = time.time()
        cached = self._jwks_cache.get(jwks_uri)
        if cached and not force_refresh and (now - cached[0]) < self._cache_ttl_sec:
            return cached[1]
        async with httpx.AsyncClient(timeout=10.0) as client:
            resp = await client.get(jwks_uri, headers={"Accept": "application/json"})
            resp.raise_for_status()
            jwks: dict[str, Any] = resp.json()
        self._jwks_cache[jwks_uri] = (now, jwks)
        return jwks

    @staticmethod
    def _find_jwk(jwks: dict[str, Any], kid: str | None) -> dict[str, Any] | None:
        keys = jwks.get("keys") or []
        if kid:
            for item in keys:
                if item.get("kid") == kid:
                    return dict(item)
            return None
        return dict(keys[0]) if len(keys) == 1 else None

    async def decode_id_token(
        self, provider_id: str, token: str, *, expected_nonce: str | None = None
    ) -> dict[str, Any]:
        import jwt
        from jwt import PyJWK
        from jwt.exceptions import PyJWTError

        spec = self.get_provider(provider_id)
        doc = await self.get_discovery(provider_id)
        jwks_uri = str(doc["jwks_uri"])
        expected_issuer = str(doc["issuer"]).rstrip("/")

        header = jwt.get_unverified_header(token)
        alg = str(header.get("alg", ""))
        if alg not in spec.allowed_algs:
            raise PyJWTError(f"Unsupported JWT algorithm: {alg}")
        kid = header.get("kid")

        jwks = await self.get_jwks(jwks_uri)
        key_dict = self._find_jwk(jwks, kid)
        if key_dict is None:
            jwks = await self.get_jwks(jwks_uri, force_refresh=True)
            key_dict = self._find_jwk(jwks, kid)
        if key_dict is None:
            raise PyJWTError("Matching signing key not found in JWKS")

        signing_key = PyJWK.from_dict(key_dict).key
        payload: dict[str, Any] = jwt.decode(
            token,
            signing_key,
            algorithms=list(spec.allowed_algs),
            audience=spec.client_id.strip(),
            issuer=expected_issuer,
            leeway=60,
        )
        if expected_nonce is not None and payload.get("nonce") != expected_nonce:
            raise PyJWTError("OIDC ID token nonce mismatch")
        return payload

    async def build_authorize_url(self, provider_id: str, redirect_uri: str) -> str:
        spec = self.get_provider(provider_id)
        doc = await self.get_discovery(provider_id)
        verifier = secrets.token_urlsafe(48)
        digest = hashlib.sha256(verifier.encode("ascii")).digest()
        challenge = base64.urlsafe_b64encode(digest).rstrip(b"=").decode("ascii")
        nonce = secrets.token_urlsafe(24)
        now = time.time()
        for k in [k for k, (exp, _) in self._pending_states.items() if exp <= now]:
            self._pending_states.pop(k, None)
        # Telegram OIDC rejects long JWT state strings ("state too long"); use compact opaque state.
        state = secrets.token_urlsafe(24)
        self._pending_states[state] = (
            now + self._state_ttl_sec,
            {
                "p": provider_id,
                "v": verifier,
                "n": nonce,
                "r": redirect_uri,
                "t": "oidc_state",
            },
        )
        params = {
            "response_type": "code",
            "client_id": spec.client_id.strip(),
            "redirect_uri": redirect_uri,
            "scope": spec.scopes.strip() or "openid profile",
            "state": state,
            "nonce": nonce,
            "code_challenge": challenge,
            "code_challenge_method": "S256",
        }
        sep = "&" if "?" in str(doc["authorization_endpoint"]) else "?"
        return f"{doc['authorization_endpoint']}{sep}{urlencode(params)}"

    async def exchange_code(
        self, code: str, state: str, *, expected_provider: str | None = None
    ) -> tuple[str, dict[str, Any]]:
        import httpx
        import jwt
        from jwt.exceptions import PyJWTError

        stored = self._pending_states.pop(state, None)
        if stored is not None:
            exp, state_data = stored
            if exp <= time.time():
                raise PyJWTError("OIDC state token expired")
        else:
            state_data = jwt.decode(state, self._state_secret, algorithms=["HS256"])
        if state_data.get("t") != "oidc_state":
            raise PyJWTError("Invalid OIDC state token type")
        provider_id = str(state_data.get("p") or "")
        if expected_provider and provider_id != expected_provider:
            raise PyJWTError(
                f"OIDC provider mismatch: expected '{expected_provider}', got '{provider_id}'"
            )
        spec = self.get_provider(provider_id)
        doc = await self.get_discovery(provider_id)
        form: dict[str, str] = {
            "grant_type": "authorization_code",
            "code": code,
            "redirect_uri": str(state_data["r"]),
            "client_id": spec.client_id.strip(),
            "code_verifier": str(state_data["v"]),
        }
        if spec.client_secret.strip():
            form["client_secret"] = spec.client_secret.strip()
        async with httpx.AsyncClient(timeout=15.0) as client:
            resp = await client.post(
                str(doc["token_endpoint"]),
                data=form,
                headers={"Accept": "application/json"},
            )
            resp.raise_for_status()
            token_json: dict[str, Any] = resp.json()
        id_token = token_json.get("id_token")
        if not id_token:
            raise ValueError("OIDC token response missing id_token")
        claims = await self.decode_id_token(
            provider_id, str(id_token), expected_nonce=state_data.get("n")
        )
        return provider_id, claims


class SupervisorOidcAutoConfigurator:
    """Auto-detect hass-oidc-server via Supervisor Core API and register OIDC clients."""

    def __init__(
        self,
        supervisor_url: str = "http://supervisor",
        supervisor_token: str | None = None,
    ) -> None:
        self.supervisor_url = supervisor_url.rstrip("/")
        self._token = supervisor_token

    def _get_token(self) -> str:
        return (
            self._token
            if self._token is not None
            else os.environ.get("SUPERVISOR_TOKEN", "")
        ).strip()

    def _headers(self) -> dict[str, str]:
        return {
            "Authorization": f"Bearer {self._get_token()}",
            "Content-Type": "application/json",
        }

    async def detect_oidc_provider(self, session: aiohttp.ClientSession) -> bool:
        """Return True if oidc_provider domain is loaded in Home Assistant Core."""
        if not self._get_token():
            return False
        try:
            async with session.get(
                f"{self.supervisor_url}/core/api/services",
                headers=self._headers(),
                timeout=aiohttp.ClientTimeout(total=5),
            ) as resp:
                if resp.status != 200:
                    return False
                services = await resp.json()
                return any(
                    isinstance(d, dict) and d.get("domain") == "oidc_provider"
                    for d in services
                )
        except (aiohttp.ClientError, TimeoutError, ValueError):
            return False

    async def ensure_oidc_client(
        self,
        session: aiohttp.ClientSession,
        *,
        client_name: str,
        redirect_uris: list[str],
        cache_file: str = "/data/oidc_client.json",
        consent_required: bool = False,
    ) -> dict[str, str] | None:
        """Return cached or newly registered OIDC client credentials from oidc_provider."""
        cached = load_addon_options(cache_file)
        if (
            cached.get("oidc_client_id")
            and cached.get("oidc_client_secret")
            and cached.get("oidc_issuer_url")
        ):
            return {k: str(v) for k, v in cached.items()}

        if not await self.detect_oidc_provider(session):
            return None

        payload = {
            "client_name": client_name,
            "redirect_uris": ",".join(redirect_uris),
            "consent_required": consent_required,
        }
        try:
            async with session.post(
                f"{self.supervisor_url}/core/api/services/oidc_provider/register_client?return_response",
                headers=self._headers(),
                json=payload,
                timeout=aiohttp.ClientTimeout(total=10),
            ) as resp:
                if resp.status != 200:
                    return None
                data = await resp.json()
        except (aiohttp.ClientError, TimeoutError, ValueError):
            return None

        service_resp = (
            data.get("service_response", data) if isinstance(data, dict) else {}
        )
        client_id = str(service_resp.get("client_id") or "").strip()
        client_secret = str(service_resp.get("client_secret") or "").strip()
        issuer_url = (
            str(service_resp.get("issuer_url") or service_resp.get("issuer") or "")
            .strip()
            .rstrip("/")
        )
        if not client_id or not client_secret:
            return None

        creds = {
            "oidc_enabled": "true",
            "oidc_issuer_url": issuer_url,
            "oidc_client_id": client_id,
            "oidc_client_secret": client_secret,
            "oidc_redirect_uri": redirect_uris[0] if redirect_uris else "",
        }
        path = Path(cache_file)
        path.parent.mkdir(parents=True, exist_ok=True)
        payload_str = json.dumps(creds, indent=2)
        fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(payload_str)
        try:
            os.chmod(path, 0o600)
        except OSError:
            _LOGGER.debug("Could not tighten permissions on %s", path)
        return creds

    @staticmethod
    def build_oauth2_proxy_env(
        creds: dict[str, str],
        *,
        upstream_url: str = "http://127.0.0.1:80",
        bypass_paths: str = "/api,/webhook,/mcp,/ws,/health",
        cookie_name: str = "_jarvis_sso",
        cookie_refresh: str = "0",
        scope: str = "openid profile email groups",
        oidc_groups_claim: str = "groups",
        redis_connection_url: str = "",
        allowed_groups: tuple[str, ...] | list[str] = (),
    ) -> dict[str, str]:
        """Generate OAuth2-Proxy environment variables for nginx/apache2 add-ons."""
        env = {
            "OAUTH2_PROXY_PROVIDER": "oidc",
            "OAUTH2_PROXY_OIDC_ISSUER_URL": creds.get("oidc_issuer_url", ""),
            "OAUTH2_PROXY_CLIENT_ID": creds.get("oidc_client_id", ""),
            "OAUTH2_PROXY_CLIENT_SECRET": creds.get("oidc_client_secret", ""),
            "OAUTH2_PROXY_REDIRECT_URL": creds.get("oidc_redirect_uri", ""),
            "OAUTH2_PROXY_UPSTREAMS": upstream_url,
            "OAUTH2_PROXY_SKIP_AUTH_ROUTES": bypass_paths,
            "OAUTH2_PROXY_COOKIE_NAME": cookie_name,
            "OAUTH2_PROXY_COOKIE_REFRESH": cookie_refresh,
            "OAUTH2_PROXY_SCOPE": scope,
            "OAUTH2_PROXY_OIDC_GROUPS_CLAIM": oidc_groups_claim,
            "OAUTH2_PROXY_CODE_CHALLENGE_METHOD": "S256",
        }
        if redis_connection_url:
            env["OAUTH2_PROXY_SESSION_STORE_TYPE"] = "redis"
            env["OAUTH2_PROXY_REDIS_CONNECTION_URL"] = redis_connection_url
        if allowed_groups:
            env["OAUTH2_PROXY_ALLOWED_GROUPS"] = ",".join(allowed_groups)
        return env

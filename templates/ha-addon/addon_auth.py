"""Standardized OIDC SSO, local break-glass password, and HA Ingress peer-trust auth.

Framework-agnostic core designed for FastAPI / Starlette / aiohttp Home Assistant
add-ons from ``FaserF/repo-template``.
"""

from __future__ import annotations

import hmac
import ipaddress
import secrets
import time
from collections.abc import Mapping
from pathlib import Path
from typing import Any
from urllib.parse import urlparse, urlunparse

import aiohttp
from addon_oidc import SupervisorOidcAutoConfigurator

if __package__:
    from . import addon_auth_tokens as _tokens
else:
    import importlib.util as _importlib_util
    import sys as _sys

    _tokens_path = Path(__file__).with_name("addon_auth_tokens.py")
    _tokens_spec = _importlib_util.spec_from_file_location(
        "addon_auth_tokens", _tokens_path
    )
    if _tokens_spec is None or _tokens_spec.loader is None:
        raise ImportError(f"Could not load {_tokens_path}")
    _tokens = _importlib_util.module_from_spec(_tokens_spec)
    _sys.modules["addon_auth_tokens"] = _tokens
    _tokens_spec.loader.exec_module(_tokens)

INGRESS_ALLOWED_PEERS = _tokens.INGRESS_ALLOWED_PEERS
# Covers HA Core, Supervisor, and sibling Hassio containers on the internal add-on bridge subnet.
_HASSIO_BRIDGE_NET = ".".join(("172", "30", "32", "0")) + "/23"
INGRESS_ALLOWED_NETWORKS: tuple[ipaddress.IPv4Network | ipaddress.IPv6Network, ...] = (
    ipaddress.ip_network(_HASSIO_BRIDGE_NET),
)
AddonAuthConfig = _tokens.AddonAuthConfig
_parse_str_tuple = _tokens._parse_str_tuple
b64u_decode = _tokens.b64u_decode
build_pkce_authorize_url = _tokens.build_pkce_authorize_url
claims_match_allowlists = _tokens.claims_match_allowlists
load_addon_options = _tokens.load_addon_options
load_or_create_session_secret = _tokens.load_or_create_session_secret
sign_session_token = _tokens.sign_session_token
verify_password_constant_time = _tokens.verify_password_constant_time
verify_rs256_id_token_claims = _tokens.verify_rs256_id_token_claims
verify_session_token = _tokens.verify_session_token


class AddonAuthManager:
    """Handles HMAC session cookies, Ingress peer checks, local password, and OIDC."""

    def __init__(self, config: AddonAuthConfig) -> None:
        self.config = config
        self._states: dict[str, tuple[float, str, str, str, str]] = {}
        self._disco_cache: dict[str, tuple[float, dict[str, Any]]] = {}
        self._jwks_cache: dict[str, tuple[float, dict[str, Any]]] = {}
        self._secret_cache: bytes | None = None
        self._backchannel_base_cache: dict[str, str] = {}

    def _backchannel_urls(self, url: str) -> list[str]:
        """Return candidate URLs for server-to-server OIDC calls (HA hairpin NAT fallback)."""
        parsed = urlparse(url)
        issuer = self.config.oidc_issuer_url.strip().rstrip("/")
        issuer_parsed = urlparse(issuer) if issuer else None
        same_origin = bool(
            issuer_parsed
            and issuer_parsed.scheme
            and issuer_parsed.netloc
            and parsed.scheme == issuer_parsed.scheme
            and parsed.netloc == issuer_parsed.netloc
        )
        is_ha_oidc = same_origin or "/oidc" in parsed.path
        if not is_ha_oidc or parsed.netloc in ("homeassistant:8123", "127.0.0.1:8123"):
            return [url]
        candidates: list[str] = [url]
        for base in ("http://homeassistant:8123", "http://127.0.0.1:8123"):
            bp = urlparse(base)
            alt = urlunparse(parsed._replace(scheme=bp.scheme, netloc=bp.netloc))
            if alt not in candidates:
                candidates.append(alt)
        cached_base = self._backchannel_base_cache.get(issuer)
        if cached_base:
            bp = urlparse(cached_base)
            preferred = urlunparse(parsed._replace(scheme=bp.scheme, netloc=bp.netloc))
            if preferred in candidates:
                candidates.remove(preferred)
                candidates.insert(0, preferred)
        return candidates

    def _record_backchannel_base(self, original_url: str, working_url: str) -> None:
        issuer = self.config.oidc_issuer_url.strip().rstrip("/")
        if not issuer or working_url == original_url:
            return
        wp = urlparse(working_url)
        if wp.scheme and wp.netloc:
            self._backchannel_base_cache[issuer] = f"{wp.scheme}://{wp.netloc}"

    def _session_secret(self) -> bytes:
        if self._secret_cache is None:
            self._secret_cache = load_or_create_session_secret(self.config.secret_file)
        return self._secret_cache

    def is_ingress_peer(self, remote_ip: str | None) -> bool:
        """Return True if the TCP peer IP is HA Supervisor Ingress, Hassio CIDR, or loopback."""
        if not remote_ip:
            return False
        raw = remote_ip.strip()
        if not raw:
            return False
        if raw in self.config.allowed_ingress_peers:
            return True
        candidate = raw[7:] if raw.lower().startswith("::ffff:") else raw
        if candidate in self.config.allowed_ingress_peers:
            return True
        try:
            addr = ipaddress.ip_address(candidate)
        except ValueError:
            return False
        if addr.is_loopback:
            return True
        if isinstance(addr, ipaddress.IPv6Address) and addr.ipv4_mapped is not None:
            addr = addr.ipv4_mapped
            if addr.is_loopback:
                return True
        return any(addr in net for net in INGRESS_ALLOWED_NETWORKS)

    def is_auth_required(
        self, remote_ip: str | None, *, has_ingress_header: bool = False
    ) -> bool:
        """Determine whether an incoming request requires user authentication."""
        if self.is_ingress_peer(remote_ip) and (
            has_ingress_header or not self.config.oidc_force_sso
        ):
            return False
        return bool(self.config.oidc_enabled or self.config.local_admin_password)

    def sign_session(self, subject: str) -> str:
        """Create an HMAC-SHA256 signed session cookie token."""
        return sign_session_token(
            self._session_secret(), subject, self.config.session_ttl_seconds
        )

    def verify_session(self, token: str | None) -> dict[str, Any] | None:
        """Verify an HMAC-SHA256 signed session cookie token."""
        return verify_session_token(self._session_secret(), token)

    def verify_local_password(self, password: str) -> bool:
        """Constant-time verification of the local break-glass admin password."""
        return verify_password_constant_time(password, self.config.local_admin_password)

    def verify_bearer_token(
        self, headers: Mapping[str, str], expected_token: str
    ) -> bool:
        """Constant-time check of Bearer, X-Api-Key, or X-Auth-Token header."""
        expected = expected_token.strip()
        if not expected:
            return False
        lower = {str(k).lower(): str(v).strip() for k, v in headers.items()}
        auth = lower.get("authorization", "")
        candidate = auth[7:].strip() if auth.lower().startswith("bearer ") else ""
        if not candidate:
            candidate = lower.get("x-api-key") or lower.get("x-auth-token") or ""
        return bool(candidate) and hmac.compare_digest(
            candidate.encode("utf-8"), expected.encode("utf-8")
        )

    @staticmethod
    def should_redirect_to_oidc(
        method: str,
        path: str,
        *,
        api_prefixes: tuple[str, ...] = (
            "/api/",
            "/cluster/",
            "/status",
            "/accounts/",
            "/switch",
            "/resume",
            "/config/",
            "/update",
            "/restart",
        ),
    ) -> bool:
        """Return False for non-GET/HEAD requests or API/control paths (never 302 API calls)."""
        if method.upper() not in ("GET", "HEAD"):
            return False
        return not path.startswith(api_prefixes)

    async def discover_oidc(self, session: aiohttp.ClientSession) -> dict[str, Any]:
        """Fetch and cache OIDC OpenID Connect discovery metadata."""
        issuer = self.config.oidc_issuer_url
        if not issuer:
            raise ValueError("oidc_issuer_url is not configured")
        now = time.time()
        cached = self._disco_cache.get(issuer)
        if cached and now - cached[0] < 3600:
            return cached[1]
        url = f"{issuer}/.well-known/openid-configuration"
        candidates = self._backchannel_urls(url)
        timeout = aiohttp.ClientTimeout(total=4 if len(candidates) > 1 else 10)
        last_err: Exception | None = None
        for candidate in candidates:
            try:
                async with session.get(candidate, timeout=timeout) as resp:
                    resp.raise_for_status()
                    data = await resp.json()
                self._record_backchannel_base(url, candidate)
                self._disco_cache[issuer] = (now, data)
                return dict(data)
            except (aiohttp.ClientError, TimeoutError) as exc:
                last_err = exc
        if last_err is not None:
            raise last_err
        raise RuntimeError("No OIDC discovery URL candidates available")

    def oidc_config_summary(self) -> dict[str, Any]:
        """Return public OIDC configuration summary for frontend login gates."""
        issuer = self.config.oidc_issuer_url.strip().rstrip("/")
        enabled = bool(
            self.config.oidc_enabled and issuer and self.config.oidc_client_id
        )
        return {
            "enabled": enabled,
            "force_sso": bool(enabled and self.config.oidc_force_sso),
            "seamless_sso": bool(enabled and self.config.oidc_seamless_sso),
            "provider_name": self.config.oidc_provider_name or "SSO via OIDC",
            "issuer_url": issuer if enabled else "",
        }

    async def get_jwks(
        self, session: aiohttp.ClientSession, jwks_uri: str
    ) -> dict[str, Any]:
        """Fetch and cache OIDC JWKS metadata."""
        now = time.time()
        cached = self._jwks_cache.get(jwks_uri)
        if cached and now - cached[0] < 300:
            return cached[1]
        candidates = self._backchannel_urls(jwks_uri)
        timeout = aiohttp.ClientTimeout(total=4 if len(candidates) > 1 else 10)
        last_err: Exception | None = None
        for candidate in candidates:
            try:
                async with session.get(candidate, timeout=timeout) as resp:
                    resp.raise_for_status()
                    data = await resp.json()
                self._record_backchannel_base(jwks_uri, candidate)
                self._jwks_cache[jwks_uri] = (now, data)
                return dict(data)
            except (aiohttp.ClientError, TimeoutError) as exc:
                last_err = exc
        if last_err is not None:
            raise last_err
        raise RuntimeError("No OIDC JWKS URL candidates available")

    @staticmethod
    def _b64u_decode(segment: str) -> bytes:
        return b64u_decode(segment)

    def verify_rs256_id_token(
        self, token: str, jwks: dict[str, Any], *, nonce: str | None = None
    ) -> dict[str, Any] | None:
        """Verify an RS256 OIDC ID token using JWKS (iss, aud, exp, optional nonce)."""
        return verify_rs256_id_token_claims(
            token,
            jwks,
            issuer_url=self.config.oidc_issuer_url,
            client_id=self.config.oidc_client_id,
            nonce=nonce,
        )

    def is_claims_allowed(self, claims: dict[str, Any]) -> bool:
        """Check verified ID token claims against optional email and group allowlists."""
        return claims_match_allowlists(
            claims,
            self.config.oidc_allowed_emails,
            self.config.oidc_allowed_groups,
        )

    def create_oidc_state(
        self, redirect_after: str = "/", *, redirect_uri: str | None = None
    ) -> tuple[str, str]:
        """Generate (state, nonce) pair with PKCE S256 verifier for OIDC flow."""
        now = time.time()
        expired = [k for k, (ts, *_) in self._states.items() if now - ts > 600]
        for k in expired:
            del self._states[k]
        state = secrets.token_urlsafe(24)
        nonce = secrets.token_urlsafe(16)
        verifier = secrets.token_urlsafe(32)
        redir = (redirect_uri or self.config.oidc_redirect_uri or "").strip()
        self._states[state] = (now, nonce, redirect_after, verifier, redir)
        return state, nonce

    def pop_oidc_state(self, state: str) -> tuple[str, str] | None:
        """Validate and consume an OIDC state token, returning (nonce, redirect_after)."""
        entry = self._states.pop(state, None)
        if not entry or time.time() - entry[0] > 600:
            return None
        return entry[1], entry[2]

    def pop_oidc_pkce_state(self, state: str) -> tuple[str, str, str, str] | None:
        """Validate and consume an OIDC state token, returning (nonce, redirect_after, verifier, redirect_uri)."""
        entry = self._states.pop(state, None)
        if not entry or time.time() - entry[0] > 600:
            return None
        return entry[1], entry[2], entry[3], entry[4]

    def build_authorize_url(
        self, authorization_endpoint: str, state: str, nonce: str
    ) -> str:
        """Build OIDC authorization redirect URL with PKCE S256."""
        entry = self._states.get(state)
        verifier = entry[3] if entry else ""
        redir = (
            entry[4] if entry and entry[4] else self.config.oidc_redirect_uri
        ) or ""
        return build_pkce_authorize_url(
            authorization_endpoint,
            client_id=self.config.oidc_client_id,
            redirect_uri=redir,
            scopes=self.config.oidc_scopes or "openid profile email groups",
            state=state,
            nonce=nonce,
            verifier=verifier,
        )

    async def exchange_code(
        self, session: aiohttp.ClientSession, code: str, state: str
    ) -> dict[str, Any] | None:
        """Exchange authorization code with PKCE verifier and verify ID token."""
        claims, _ = await self.exchange_code_with_redirect(session, code, state)
        return claims

    async def exchange_code_with_redirect(
        self, session: aiohttp.ClientSession, code: str, state: str
    ) -> tuple[dict[str, Any] | None, str]:
        """Exchange authorization code with PKCE verifier and return (claims, redirect_after)."""
        popped = self.pop_oidc_pkce_state(state)
        if not popped or not code:
            return None, "/"
        nonce, redirect_after, verifier, redir = popped
        disco = await self.discover_oidc(session)
        form: dict[str, str] = {
            "grant_type": "authorization_code",
            "code": code,
            "redirect_uri": redir or self.config.oidc_redirect_uri,
            "client_id": self.config.oidc_client_id,
            "code_verifier": verifier,
        }
        if self.config.oidc_client_secret:
            form["client_secret"] = self.config.oidc_client_secret
        token_url = disco["token_endpoint"]
        candidates = self._backchannel_urls(token_url)
        timeout = aiohttp.ClientTimeout(total=4 if len(candidates) > 1 else 10)
        tok_data: dict[str, Any] | None = None
        last_err: Exception | None = None
        for candidate in candidates:
            try:
                async with session.post(candidate, data=form, timeout=timeout) as resp:
                    if resp.status != 200:
                        return None, redirect_after
                    tok_data = await resp.json()
                self._record_backchannel_base(token_url, candidate)
                break
            except (aiohttp.ClientError, TimeoutError) as exc:
                last_err = exc
        if tok_data is None:
            if last_err is not None:
                raise last_err
            return None, redirect_after
        id_tok = tok_data.get("id_token", "")
        if not id_tok:
            return None, redirect_after
        jwks = await self.get_jwks(session, disco["jwks_uri"])
        claims = self.verify_rs256_id_token(id_tok, jwks, nonce=nonce)
        if not claims or not self.is_claims_allowed(claims):
            return None, redirect_after
        return claims, redirect_after


__all__ = [
    "INGRESS_ALLOWED_NETWORKS",
    "INGRESS_ALLOWED_PEERS",
    "AddonAuthManager",
    "SupervisorOidcAutoConfigurator",
]

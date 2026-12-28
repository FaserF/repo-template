"""Config, HMAC session cookie, RS256 ID token, and PKCE helpers for add-on auth."""

from __future__ import annotations

import base64
import hashlib
import hmac
import json
import logging
import os
import secrets
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any
from urllib.parse import urlencode

INGRESS_ALLOWED_PEERS: frozenset[str] = frozenset(
    {
        "172.30.32.2",
        "::ffff:172.30.32.2",
        "172.30.32.1",
        "::ffff:172.30.32.1",
        "127.0.0.1",
        "::1",
        "::ffff:127.0.0.1",
    }
)


def load_addon_options(options_path: str = "/data/options.json") -> dict[str, Any]:
    """Load HA Supervisor /data/options.json safely."""
    p = Path(options_path)
    if not p.is_file():
        return {}
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except (OSError, ValueError):
        return {}


def _parse_str_tuple(raw: Any) -> tuple[str, ...]:
    """Normalize a list, tuple, or comma-separated string into a stripped tuple."""
    if not raw:
        return ()
    if isinstance(raw, str):
        return tuple(p.strip() for p in raw.split(",") if p.strip())
    if isinstance(raw, (list, tuple, set)):
        return tuple(str(p).strip() for p in raw if str(p).strip())
    return ()


@dataclass(slots=True)
class AddonAuthConfig:
    """Configuration for add-on OIDC, Ingress, and local break-glass auth."""

    cookie_name: str = "addon_session"
    session_ttl_seconds: int = 86400
    secret_file: str = "/data/.addon_session_secret"
    options_file: str = "/data/options.json"
    oidc_enabled: bool = False
    oidc_force_sso: bool = False
    oidc_seamless_sso: bool = True
    oidc_provider_name: str = "SSO via OIDC"
    oidc_issuer_url: str = ""
    oidc_client_id: str = ""
    oidc_client_secret: str = ""
    oidc_redirect_uri: str = ""
    oidc_scopes: str = "openid profile email groups"
    oidc_allowed_emails: tuple[str, ...] = ()
    oidc_allowed_groups: tuple[str, ...] = ()
    local_admin_password: str = ""
    allowed_ingress_peers: frozenset[str] = field(
        default_factory=lambda: INGRESS_ALLOWED_PEERS
    )

    @classmethod
    def from_env_and_options(
        cls,
        *,
        cookie_name: str = "addon_session",
        secret_file: str = "/data/.addon_session_secret",
        options_file: str = "/data/options.json",
    ) -> AddonAuthConfig:
        """Build auth config from environment variables with /data/options.json fallback."""
        opts = load_addon_options(options_file)
        cached_oidc = load_addon_options("/data/oidc_client.json")

        def _get(key: str, default: Any = "") -> Any:
            env_val = os.environ.get(key.upper())
            if env_val is not None and env_val != "":
                if isinstance(default, bool):
                    return env_val.strip().lower() in ("1", "true", "yes", "on")
                return env_val.strip()
            val = opts.get(key.lower())
            if val not in (None, ""):
                return val
            cached_val = cached_oidc.get(key.lower())
            if cached_val not in (None, ""):
                if isinstance(default, bool):
                    return str(cached_val).strip().lower() in ("1", "true", "yes", "on")
                return cached_val
            return default

        return cls(
            cookie_name=cookie_name,
            secret_file=secret_file,
            options_file=options_file,
            oidc_enabled=bool(_get("oidc_enabled", False)),
            oidc_force_sso=bool(_get("oidc_force_sso", False)),
            oidc_seamless_sso=bool(_get("oidc_seamless_sso", True)),
            oidc_provider_name=str(_get("oidc_provider_name", "SSO via OIDC")),
            oidc_issuer_url=str(_get("oidc_issuer_url", "")).rstrip("/"),
            oidc_client_id=str(_get("oidc_client_id", "")),
            oidc_client_secret=str(_get("oidc_client_secret", "")),
            oidc_redirect_uri=str(_get("oidc_redirect_uri", "")),
            oidc_scopes=str(_get("oidc_scopes", "openid profile email groups")).strip()
            or "openid profile email groups",
            oidc_allowed_emails=tuple(
                e.lower() for e in _parse_str_tuple(_get("oidc_allowed_emails", ()))
            ),
            oidc_allowed_groups=tuple(
                g.lower() for g in _parse_str_tuple(_get("oidc_allowed_groups", ()))
            ),
            local_admin_password=str(_get("local_admin_password", "")),
        )


def b64u_decode(segment: str) -> bytes:
    """Decode an unpadded URL-safe Base64 segment."""
    return base64.urlsafe_b64decode(segment + "=" * (-len(segment) % 4))


def load_or_create_session_secret(secret_file: str) -> bytes:
    """Load session signing secret from env or file, generating one if absent."""
    env_sec = (
        os.environ.get("ADDON_SESSION_SECRET", "").strip()
        or os.environ.get("AGY_SESSION_SECRET", "").strip()
    )
    if env_sec:
        return env_sec.encode("utf-8")
    p = Path(secret_file)
    if p.is_file():
        return p.read_text(encoding="utf-8").strip().encode("utf-8")
    generated = secrets.token_hex(32)
    try:
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(generated, encoding="utf-8")
    except OSError as err:
        logging.getLogger(__name__).debug("Could not persist session secret %s: %s", secret_file, err)
    return generated.encode("utf-8")


def sign_session_token(secret: bytes, subject: str, ttl_seconds: int) -> str:
    """Create an HMAC-SHA256 signed session cookie token."""
    payload = json.dumps(
        {"sub": subject, "exp": int(time.time()) + ttl_seconds},
        separators=(",", ":"),
    ).encode("utf-8")
    b64 = base64.urlsafe_b64encode(payload).decode("ascii").rstrip("=")
    sig = hmac.new(secret, b64.encode("ascii"), hashlib.sha256).hexdigest()
    return f"{b64}.{sig}"


def verify_session_token(secret: bytes, token: str | None) -> dict[str, Any] | None:
    """Verify an HMAC-SHA256 signed session cookie token."""
    if not token or "." not in token:
        return None
    b64, sig = token.rsplit(".", 1)
    expected = hmac.new(secret, b64.encode("ascii"), hashlib.sha256).hexdigest()
    if not hmac.compare_digest(sig, expected):
        return None
    try:
        payload = json.loads(b64u_decode(b64).decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return None
    if not isinstance(payload, dict) or int(payload.get("exp", 0)) < int(time.time()):
        return None
    return payload


def verify_password_constant_time(password: str, expected: str) -> bool:
    """Constant-time verification of the local break-glass admin password."""
    if not expected or not password:
        return False
    return hmac.compare_digest(password.encode("utf-8"), expected.encode("utf-8"))


def verify_rs256_id_token_claims(
    token: str,
    jwks: dict[str, Any],
    *,
    issuer_url: str,
    client_id: str,
    nonce: str | None = None,
) -> dict[str, Any] | None:
    """Verify an RS256 OIDC ID token using JWKS (iss, aud, exp, optional nonce)."""
    parts = token.split(".")
    if len(parts) != 3:
        return None
    try:
        hdr = json.loads(b64u_decode(parts[0]).decode("utf-8"))
        claims = json.loads(b64u_decode(parts[1]).decode("utf-8"))
        sig = b64u_decode(parts[2])
    except (ValueError, UnicodeDecodeError):
        return None
    if hdr.get("alg") != "RS256":
        return None
    kid = hdr.get("kid")
    key = next(
        (
            k
            for k in jwks.get("keys", [])
            if k.get("kty") == "RSA" and (not kid or k.get("kid") == kid)
        ),
        None,
    )
    if not key:
        return None
    n = int.from_bytes(b64u_decode(key["n"]), "big")
    e = int.from_bytes(b64u_decode(key["e"]), "big")
    k_len = (n.bit_length() + 7) // 8
    em = pow(int.from_bytes(sig, "big"), e, n).to_bytes(k_len, "big")
    digest_info = (
        bytes.fromhex("3031300d060960864801650304020105000420")
        + hashlib.sha256(f"{parts[0]}.{parts[1]}".encode("ascii")).digest()
    )
    ps_len = k_len - len(digest_info) - 3
    if ps_len < 8 or em != b"\x00\x01" + (b"\xff" * ps_len) + b"\x00" + digest_info:
        return None
    if int(claims.get("exp") or 0) + 30 < int(time.time()):
        return None
    if str(claims.get("iss") or "").rstrip("/") != issuer_url.rstrip("/"):
        return None
    aud = claims.get("aud")
    if not (aud == client_id or (isinstance(aud, list) and client_id in aud)):
        return None
    if nonce is not None and claims.get("nonce") != nonce:
        return None
    return claims


def claims_match_allowlists(
    claims: dict[str, Any],
    allowed_emails: tuple[str, ...],
    allowed_groups: tuple[str, ...],
) -> bool:
    """Check verified ID token claims against optional email and group allowlists."""
    if allowed_emails:
        raw_emails: list[str] = []
        if claims.get("email"):
            raw_emails.append(str(claims["email"]).strip().lower())
        if isinstance(claims.get("emails"), list):
            raw_emails.extend(str(e).strip().lower() for e in claims["emails"] if e)
        if not any(e in allowed_emails for e in raw_emails):
            return False
    if allowed_groups:
        raw_groups = claims.get("groups") or []
        groups = (
            {str(g).strip().lower() for g in raw_groups}
            if isinstance(raw_groups, list)
            else set()
        )
        if not any(g in allowed_groups for g in groups):
            return False
    return True


def build_pkce_authorize_url(
    authorization_endpoint: str,
    *,
    client_id: str,
    redirect_uri: str,
    scopes: str,
    state: str,
    nonce: str,
    verifier: str,
) -> str:
    """Build OIDC authorization redirect URL with PKCE S256."""
    query: dict[str, str] = {
        "response_type": "code",
        "client_id": client_id,
        "redirect_uri": redirect_uri,
        "scope": scopes or "openid profile email groups",
        "state": state,
        "nonce": nonce,
    }
    if verifier:
        challenge = (
            base64.urlsafe_b64encode(hashlib.sha256(verifier.encode("ascii")).digest())
            .rstrip(b"=")
            .decode("ascii")
        )
        query["code_challenge"] = challenge
        query["code_challenge_method"] = "S256"
    params = urlencode(query)
    sep = "&" if "?" in authorization_endpoint else "?"
    return f"{authorization_endpoint}{sep}{params}"

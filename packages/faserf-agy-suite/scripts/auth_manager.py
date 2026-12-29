"""HA OIDC SSO (PKCE S256) browser/headless login and private service credential store."""

from __future__ import annotations

import base64
import hashlib
import http.server
import json
import logging
import os
import secrets
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
from pathlib import Path
from typing import Any

from config_store import load_config, suite_data_dir

logger = logging.getLogger("faserf_agy_suite.auth")

AUTH_FILE_NAME = "auth.local.json"
HTTP_TIMEOUT_S = 15
DEFAULT_CALLBACK_PORT = 18923
_ACTIVE_SERVER: http.server.HTTPServer | None = None


def auth_path() -> Path:
    """Return path to the private local credential file."""
    return suite_data_dir() / AUTH_FILE_NAME


def load_auth() -> dict[str, Any]:
    """Load private local credentials without logging secret values."""
    p = auth_path()
    if not p.is_file():
        return {"oidc": {}, "services": {}}
    try:
        data = json.loads(p.read_text(encoding="utf-8"))
        if isinstance(data, dict):
            data.setdefault("oidc", {})
            data.setdefault("services", {})
            return data
    except (OSError, json.JSONDecodeError) as exc:
        logger.warning("Failed reading auth file %s: %s", p, exc)
    return {"oidc": {}, "services": {}}


def save_auth(data: dict[str, Any]) -> Path:
    """Atomically save credentials with 0600 permissions on POSIX."""
    p = auth_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    tmp = p.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    tmp.replace(p)
    try:
        os.chmod(p, 0o600)
    except OSError as exc:
        logger.debug("chmod skipped on %s: %s", p, exc)
    return p


def get_service_token(service: str) -> str:
    """Resolve bearer/API token from env vars first, then auth.local.json."""
    env_map = {
        "mcphub": ("MCPHUB_TOKEN", "MCPHUB_API_KEY"),
        "omniroute": ("OMNIROUTE_API_KEY", "OMNIROUTE_TOKEN"),
        "paseo": ("PASEO_TOKEN", "PASEO_API_KEY"),
        "opencode": ("OPENCODE_TOKEN", "PASEO_TOKEN"),
        "agx": ("AGX_API_KEY", "AGX_TOKEN"),
        "vector": ("AGY_VECTOR_DB_DSN", "PG_DSN"),
        "build_runner": ("FASERF_BUILD_QUEUE_TOKEN",),
    }
    for env_key in env_map.get(service, ()):
        val = os.environ.get(env_key, "").strip()
        if val:
            return val
    auth = load_auth()
    svc = auth.get("services", {}).get(service, {})
    return str(svc.get("token") or "").strip() if isinstance(svc, dict) else ""


def set_service_credentials(service: str, *, url: str = "", token: str = "") -> dict[str, Any]:
    """Store service endpoint and optional token in auth.local.json."""
    if service not in {"mcphub", "omniroute", "paseo", "opencode", "agx", "vector", "build_runner"}:
        raise ValueError(f"Unsupported service: {service}")
    data = load_auth()
    entry = dict(data["services"].get(service) or {})
    if url:
        entry["url"] = url.strip().rstrip("/")
    if token:
        entry["token"] = token.strip()
    entry["updated_at"] = int(time.time())
    data["services"][service] = entry
    save_auth(data)
    return {"service": service, "has_url": bool(entry.get("url")), "has_token": bool(entry.get("token"))}


def redacted_status() -> dict[str, Any]:
    """Return safe, redacted authentication status across OIDC and services."""
    data = load_auth()
    cfg_svc = load_config().get("services") or {}
    oidc = data.get("oidc") or {}
    exp = int(oidc.get("expires_at") or 0)
    oidc_valid = bool(oidc.get("access_token")) and (exp == 0 or exp > int(time.time()))
    url_keys = {"mcphub": "mcphub_url", "omniroute": "omniroute_url", "paseo": "paseo_url", "opencode": "opencode_url", "agx": "agx_url", "vector": "embed_url"}
    services: dict[str, dict[str, Any]] = {}
    for name, cfg_key in url_keys.items():
        entry = data.get("services", {}).get(name) or {}
        tok = get_service_token(name)
        has_url = bool(str(entry.get("url") or "").strip() or str(cfg_svc.get(cfg_key) or "").strip())
        services[name] = {
            "has_token": bool(tok),
            "url_configured": has_url,
            "source": "env/local" if tok else "missing",
        }
    return {
        "auth_file": str(auth_path()),
        "oidc": {
            "signed_in": oidc_valid,
            "issuer": str(oidc.get("issuer") or cfg_svc.get("oidc_issuer_url") or ""),
            "subject": str(oidc.get("subject") or ""),
            "expires_at": exp,
            "pending": bool(data.get("pending_oidc")),
        },
        "services": services,
    }


def _b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode("ascii").rstrip("=")


def discover_oidc(issuer_url: str) -> dict[str, Any]:
    """Fetch OpenID Connect discovery metadata."""
    url = f"{issuer_url.rstrip('/')}/.well-known/openid-configuration"
    req = urllib.request.Request(url, headers={"Accept": "application/json", "User-Agent": "faserf-agy-suite/1.5"})
    with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT_S) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _exchange_code(
    token_url: str,
    *,
    client_id: str,
    code: str,
    redirect_uri: str,
    verifier: str,
    client_secret: str = "",
) -> dict[str, Any]:
    params = {
        "grant_type": "authorization_code",
        "client_id": client_id,
        "code": code,
        "redirect_uri": redirect_uri,
        "code_verifier": verifier,
    }
    if client_secret:
        params["client_secret"] = client_secret
    body = urllib.parse.urlencode(params).encode("utf-8")
    req = urllib.request.Request(
        token_url,
        data=body,
        headers={"Content-Type": "application/x-www-form-urlencoded", "Accept": "application/json"},
        method="POST",
    )
    with urllib.request.urlopen(req, timeout=HTTP_TIMEOUT_S) as resp:
        return json.loads(resp.read().decode("utf-8"))


def _store_tokens(issuer_url: str, client_id: str, disco: dict[str, Any], tokens: dict[str, Any]) -> dict[str, Any]:
    subject = ""
    userinfo_url = str(disco.get("userinfo_endpoint") or "")
    access_token = str(tokens.get("access_token") or "")
    if userinfo_url and access_token:
        try:
            req = urllib.request.Request(userinfo_url, headers={"Authorization": f"Bearer {access_token}"})
            with urllib.request.urlopen(req, timeout=10) as resp:
                info = json.loads(resp.read().decode("utf-8"))
                subject = str(info.get("preferred_username") or info.get("email") or info.get("sub") or "")
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            logger.debug("userinfo fetch skipped: %s", exc)
    expires_in = int(tokens.get("expires_in") or 3600)
    auth_data = load_auth()
    prev_secret = str((auth_data.get("oidc") or {}).get("client_secret") or "")
    auth_data["oidc"] = {
        "issuer": issuer_url.rstrip("/"),
        "client_id": client_id,
        "client_secret": prev_secret,
        "access_token": access_token,
        "refresh_token": str(tokens.get("refresh_token") or ""),
        "subject": subject,
        "expires_at": int(time.time()) + expires_in,
    }
    auth_data.pop("pending_oidc", None)
    save_auth(auth_data)
    return {"ok": True, "signed_in": bool(access_token), "subject": subject, "expires_at": auth_data["oidc"]["expires_at"]}


def start_oidc_flow(
    issuer_url: str,
    client_id: str,
    *,
    scopes: str = "openid profile email",
    port: int = DEFAULT_CALLBACK_PORT,
    open_browser: bool = False,
) -> dict[str, Any]:
    """Start a non-blocking PKCE (S256) login flow and return the auth URL immediately."""
    global _ACTIVE_SERVER
    if not issuer_url or not client_id:
        raise ValueError("issuer_url and client_id are required for OIDC login")
    disco = discover_oidc(issuer_url)
    verifier = _b64url(secrets.token_bytes(48))
    challenge = _b64url(hashlib.sha256(verifier.encode("ascii")).digest())
    state = secrets.token_urlsafe(24)
    is_cimd = client_id.startswith("https://")

    if _ACTIVE_SERVER is not None:
        try:
            _ACTIVE_SERVER.shutdown()
            _ACTIVE_SERVER.server_close()
        except OSError as exc:
            logger.debug("Closing prior OIDC server: %s", exc)
        _ACTIVE_SERVER = None

    class _CallbackHandler(http.server.BaseHTTPRequestHandler):
        def do_GET(self) -> None:
            parsed = urllib.parse.urlparse(self.path)
            qs = urllib.parse.parse_qs(parsed.query)
            if qs.get("state", [""])[0] != state:
                self.send_response(400)
                self.end_headers()
                self.wfile.write(b"Invalid OIDC state.")
                return
            code = qs.get("code", [""])[0]
            err = qs.get("error", [""])[0]
            if err or not code:
                self.send_response(400)
                self.end_headers()
                self.wfile.write(f"OIDC sign-in failed: {err or 'missing code'}".encode())
                return
            try:
                complete_oidc_callback(self.path)
                self.send_response(200)
                self.send_header("Content-Type", "text/html; charset=utf-8")
                self.end_headers()
                self.wfile.write(b"<h3>Signed in to FaserF AGY Suite. You may close this tab.</h3>")
            except Exception as exc:
                self.send_response(500)
                self.end_headers()
                self.wfile.write(f"Token exchange failed: {exc}".encode())

        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            return

    try:
        server = http.server.HTTPServer(("127.0.0.1", port), _CallbackHandler)
    except OSError:
        if is_cimd:
            raise
        server = http.server.HTTPServer(("127.0.0.1", 0), _CallbackHandler)
    bound_port = server.server_address[1]
    redirect_uri = f"http://127.0.0.1:{bound_port}/callback"
    _ACTIVE_SERVER = server

    auth_data = load_auth()
    auth_data["pending_oidc"] = {
        "issuer": issuer_url.rstrip("/"),
        "client_id": client_id,
        "token_endpoint": str(disco["token_endpoint"]),
        "userinfo_endpoint": str(disco.get("userinfo_endpoint") or ""),
        "redirect_uri": redirect_uri,
        "verifier": verifier,
        "state": state,
        "created_at": int(time.time()),
    }
    save_auth(auth_data)

    params = urllib.parse.urlencode(
        {
            "response_type": "code",
            "client_id": client_id,
            "redirect_uri": redirect_uri,
            "scope": scopes,
            "state": state,
            "code_challenge": challenge,
            "code_challenge_method": "S256",
        }
    )
    auth_url = f"{disco['authorization_endpoint']}?{params}"

    def _serve_once() -> None:
        server.timeout = 180
        try:
            server.handle_request()
        finally:
            try:
                server.server_close()
            except OSError as exc:
                logger.debug("OIDC server close error: %s", exc)

    threading.Thread(target=_serve_once, daemon=True).start()
    if open_browser:
        webbrowser.open(auth_url)
    return {"ok": True, "auth_url": auth_url, "redirect_uri": redirect_uri, "pending": True}


def complete_oidc_callback(callback_url_or_code: str) -> dict[str, Any]:
    """Finish a pending PKCE login from a callback URL/query string or raw code."""
    auth_data = load_auth()
    pending = auth_data.get("pending_oidc")
    if not isinstance(pending, dict) or not pending.get("verifier"):
        raise RuntimeError("No pending OIDC login flow. Click 'Sign in with Home Assistant' first.")
    raw = callback_url_or_code.strip()
    if "code=" in raw:
        parsed = urllib.parse.urlparse(raw)
        qs = urllib.parse.parse_qs(parsed.query)
        state = qs.get("state", [""])[0]
        if state and state != pending.get("state"):
            raise ValueError("OIDC state mismatch.")
        code = qs.get("code", [""])[0]
    else:
        code = raw
    if not code:
        raise ValueError("Missing authorization code.")
    secret = str((auth_data.get("oidc") or {}).get("client_secret") or "")
    tokens = _exchange_code(
        str(pending["token_endpoint"]),
        client_id=str(pending["client_id"]),
        code=code,
        redirect_uri=str(pending["redirect_uri"]),
        verifier=str(pending["verifier"]),
        client_secret=secret,
    )
    return _store_tokens(str(pending["issuer"]), str(pending["client_id"]), pending, tokens)


def oidc_logout() -> dict[str, Any]:
    """Clear stored OIDC session tokens and any pending login state."""
    auth_data = load_auth()
    prev_secret = str((auth_data.get("oidc") or {}).get("client_secret") or "")
    auth_data["oidc"] = {"client_secret": prev_secret} if prev_secret else {}
    auth_data.pop("pending_oidc", None)
    save_auth(auth_data)
    return {"ok": True, "signed_in": False}


def oidc_pkce_login(
    issuer_url: str,
    client_id: str,
    *,
    scopes: str = "openid profile email",
    open_browser: bool = True,
    timeout_s: int = 120,
) -> dict[str, Any]:
    """Blocking CLI PKCE login helper wrapping start_oidc_flow."""
    started = start_oidc_flow(issuer_url, client_id, scopes=scopes, open_browser=open_browser)
    if not open_browser:
        print(f"Open this URL to sign in:\n{started['auth_url']}")
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        st = redacted_status()["oidc"]
        if st["signed_in"]:
            return {"signed_in": True, "subject": st["subject"], "expires_at": st["expires_at"]}
        time.sleep(0.5)
    raise TimeoutError("OIDC sign-in timed out waiting for browser callback")

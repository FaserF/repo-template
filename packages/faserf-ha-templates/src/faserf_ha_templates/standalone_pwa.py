"""Reusable Standalone PWA & Configurable Auth (Ingress Only / OIDC / None) for HA integrations.

Serves a zero-chrome standalone HTML5 PWA shell, Web App Manifest, Service Worker,
session info endpoint, and HTTP JSON-RPC bridge dispatching allowlisted websocket_api
commands directly into Home Assistant's registered handlers.
"""

from __future__ import annotations

import asyncio
import hashlib
import html
import logging
from dataclasses import dataclass
from typing import TYPE_CHECKING, Any, Final

if TYPE_CHECKING:
    from collections.abc import Callable
    from pathlib import Path

    from aiohttp import web
    from homeassistant.core import HomeAssistant

_LOGGER = logging.getLogger(__name__)

PWA_AUTH_INGRESS_ONLY: Final = "ingress_only"
PWA_AUTH_OIDC: Final = "oidc"
PWA_AUTH_NONE: Final = "none"
VALID_PWA_AUTH_MODES: Final = (
    PWA_AUTH_INGRESS_ONLY,
    PWA_AUTH_OIDC,
    PWA_AUTH_NONE,
)

OIDC_HEADER_NAMES: Final = (
    "X-OIDC-Access-Token",
    "X-Faserf-OIDC-Token",
)


@dataclass(frozen=True, slots=True)
class StandalonePwaConfig:
    """Declarative config for a standalone HA integration PWA."""

    domain: str
    title: str
    short_name: str
    element: str
    static_pwa_dir: Path
    entry_js: str
    ws_prefix: str
    icon_192_url: str
    icon_512_url: str
    get_auth_mode: Callable[[HomeAssistant], str]
    get_allowed_groups: Callable[[HomeAssistant], tuple[str, ...]]
    get_oidc_issuer: Callable[[HomeAssistant], str | None] | None = None
    theme_color: str = "#03a9f4"
    background_color: str = "#070a0f"
    version: str = "1.0.0"


def normalize_pwa_auth_mode(raw: Any) -> str:
    """Return a valid auth mode string, defaulting safely to ingress_only."""
    val = str(raw or "").strip().lower()
    if val in VALID_PWA_AUTH_MODES:
        return val
    return PWA_AUTH_INGRESS_ONLY


def _file_hash(path: Path) -> str | None:
    if not path.is_file():
        return None
    return hashlib.sha256(path.read_bytes()).hexdigest()[:16]


def _extract_oidc_token(request: web.Request) -> str | None:
    for header in OIDC_HEADER_NAMES:
        val = request.headers.get(header)
        if val and val.strip():
            token = val.strip()
            if token.lower().startswith("bearer "):
                token = token[7:].strip()
            if token:
                return token
    return None


def _candidate_oidc_issuers(
    hass: HomeAssistant,
    request: web.Request,
    config: StandalonePwaConfig,
) -> list[str]:
    issuers: list[str] = []
    if config.get_oidc_issuer is not None:
        explicit = config.get_oidc_issuer(hass)
        if explicit:
            issuers.append(explicit.rstrip("/"))
    try:
        from custom_components.oidc_provider.token_validator import (
            get_issuer_from_request,
        )

        req_issuer = get_issuer_from_request(request)
        if req_issuer:
            base = req_issuer.rstrip("/")
            if not base.endswith("/oidc"):
                base = f"{base}/oidc"
            if base not in issuers:
                issuers.append(base)
    except Exception:
        _LOGGER.debug("Could not derive OIDC issuer from request", exc_info=True)
    ext_url = getattr(getattr(hass, "config", None), "external_url", None)
    if isinstance(ext_url, str) and ext_url.strip():
        base = f"{ext_url.rstrip('/')}/oidc"
        if base not in issuers:
            issuers.append(base)
    return issuers


def _validate_oidc_claims(
    hass: HomeAssistant,
    request: web.Request,
    config: StandalonePwaConfig,
    token: str,
) -> dict[str, Any] | None:
    """Validate an OIDC access token in-process using hass-oidc-server."""
    try:
        from custom_components.oidc_provider.token_validator import (
            validate_access_token,
        )
    except ImportError:
        _LOGGER.error(
            "oidc_provider integration is not installed; rejecting OIDC token"
        )
        return None

    for issuer in _candidate_oidc_issuers(hass, request, config):
        payload = validate_access_token(hass, token, expected_issuer=issuer)
        if payload is not None:
            return payload
    return None


def _groups_match(
    allowed: tuple[str, ...],
    claims: dict[str, Any],
    ha_user: Any | None,
) -> bool:
    if not allowed:
        return True
    allowed_set = {g.strip().lower() for g in allowed if g.strip()}
    if not allowed_set:
        return True
    raw_groups = claims.get("groups")
    if isinstance(raw_groups, list):
        token_groups = {str(g).strip().lower() for g in raw_groups if g}
        if token_groups & allowed_set:
            return True
    elif (
        isinstance(raw_groups, str)
        and raw_groups.strip()
        and raw_groups.strip().lower() in allowed_set
    ):
        return True
    if ha_user is not None:
        if "owner" in allowed_set and getattr(ha_user, "is_owner", False):
            return True
        if "admin" in allowed_set and getattr(ha_user, "is_admin", False):
            return True
    return False


async def _find_default_admin_user(hass: HomeAssistant) -> Any | None:
    auth = getattr(hass, "auth", None)
    if auth is None or not hasattr(auth, "async_get_users"):
        return None
    users = await auth.async_get_users()
    for user in users:
        if getattr(user, "is_active", False) and (
            getattr(user, "is_owner", False) or getattr(user, "is_admin", False)
        ):
            return user
    return None


async def async_authenticate_pwa_request(
    hass: HomeAssistant,
    request: web.Request,
    config: StandalonePwaConfig,
) -> tuple[bool, dict[str, Any] | None, str]:
    """Authenticate a standalone PWA request per configured mode.

    Returns ``(ok, context, mode_or_error_code)``.
    """
    mode = normalize_pwa_auth_mode(config.get_auth_mode(hass))

    ha_user = request.get("hass_user")
    if ha_user is not None:
        return True, {"user": ha_user, "claims": {}, "auth_mode": mode}, mode

    if mode == PWA_AUTH_INGRESS_ONLY:
        return False, None, "ingress_only"

    if mode == PWA_AUTH_NONE:
        admin_user = await _find_default_admin_user(hass)
        return True, {"user": admin_user, "claims": {}, "auth_mode": mode}, mode

    # mode == PWA_AUTH_OIDC
    token = _extract_oidc_token(request)
    if not token:
        return False, None, "missing_oidc_token"

    claims = _validate_oidc_claims(hass, request, config, token)
    if claims is None:
        return False, None, "invalid_oidc_token"

    sub = str(claims.get("sub") or "")
    resolved_user = None
    auth = getattr(hass, "auth", None)
    if sub and auth is not None and hasattr(auth, "async_get_user"):
        resolved_user = await auth.async_get_user(sub)

    allowed_groups = config.get_allowed_groups(hass)
    if not _groups_match(allowed_groups, claims, resolved_user):
        return False, None, "forbidden_group"

    return True, {"user": resolved_user, "claims": claims, "auth_mode": mode}, mode


class _HttpWsBridgeConnection:
    """Minimal ActiveConnection shim to dispatch HA websocket_api handlers over HTTP."""

    def __init__(self, hass: HomeAssistant, user: Any | None) -> None:
        self.hass = hass
        self.user = user
        self.logger = _LOGGER
        self.subscriptions: dict[Any, Any] = {}
        self.future: asyncio.Future[tuple[bool, Any]] = (
            asyncio.get_running_loop().create_future()
        )

    def send_result(self, msg_id: Any, result: Any = None) -> None:
        if not self.future.done():
            self.future.set_result((True, result))

    def send_error(self, msg_id: Any, code: str, message: str) -> None:
        if not self.future.done():
            self.future.set_result((False, {"code": code, "message": message}))

    def send_message(self, message: Any) -> None:
        if (
            isinstance(message, dict)
            and not self.future.done()
            and message.get("type") == "result"
        ):
            if message.get("success"):
                self.future.set_result((True, message.get("result")))
            else:
                self.future.set_result(
                    (
                        False,
                        message.get("error") or {"code": "error", "message": "Failed"},
                    )
                )

    def async_handle_exception(self, msg: dict[str, Any], err: Exception) -> None:
        self.send_error(msg.get("id", 1), "unknown_error", str(err))


def _serialize_user(user: Any | None, claims: dict[str, Any]) -> dict[str, Any]:
    if user is not None:
        return {
            "id": getattr(user, "id", ""),
            "name": getattr(user, "name", "") or claims.get("name") or "User",
            "is_admin": bool(
                getattr(user, "is_admin", False) or getattr(user, "is_owner", False)
            ),
        }
    return {
        "id": str(claims.get("sub") or ""),
        "name": str(claims.get("name") or claims.get("email") or "Standalone User"),
        "is_admin": False,
    }


def _build_shell_html(config: StandalonePwaConfig, entry_hash: str) -> str:
    title = html.escape(config.title)
    short = html.escape(config.short_name)
    theme = html.escape(config.theme_color)
    bg = html.escape(config.background_color)
    icon_192 = html.escape(config.icon_192_url)
    elem = html.escape(config.element)
    entry_url = f"/api/{config.domain}/static/pwa/{config.entry_js}?v={entry_hash}"
    return f"""<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover" />
  <meta name="theme-color" content="{theme}" />
  <meta name="apple-mobile-web-app-capable" content="yes" />
  <meta name="apple-mobile-web-app-status-bar-style" content="black-translucent" />
  <meta name="apple-mobile-web-app-title" content="{short}" />
  <title>{title}</title>
  <link rel="manifest" href="manifest.webmanifest" />
  <link rel="apple-touch-icon" href="{icon_192}" />
  <style>
    html, body {{ margin: 0; padding: 0; min-height: 100%; background: {bg}; color: #f3f6fb; font-family: system-ui, -apple-system, sans-serif; }}
  </style>
  <script type="module" src="{entry_url}"></script>
</head>
<body>
  <{elem} standalone></{elem}>
</body>
</html>"""


def _register_views(hass: HomeAssistant, config: StandalonePwaConfig) -> None:
    from aiohttp import web
    from homeassistant.components.http import HomeAssistantView

    base = f"/api/{config.domain}/pwa"
    no_cache = {"Cache-Control": "no-store, no-cache, must-revalidate"}

    def _auth_error_response(reason: str) -> web.Response:
        status = 403 if reason in ("ingress_only", "forbidden_group") else 401
        return web.json_response(
            {
                "ok": False,
                "error": {"code": reason, "message": f"Access denied ({reason})"},
            },
            status=status,
            headers=no_cache,
        )

    class StandaloneManifestView(HomeAssistantView):
        url = f"{base}/manifest.webmanifest"
        name = f"api:{config.domain}:pwa:manifest"
        requires_auth = False

        async def get(self, _request: web.Request) -> web.Response:
            manifest = {
                "name": config.title,
                "short_name": config.short_name,
                "start_url": "/",
                "scope": "/",
                "display": "standalone",
                "background_color": config.background_color,
                "theme_color": config.theme_color,
                "icons": [
                    {
                        "src": config.icon_192_url,
                        "sizes": "192x192",
                        "type": "image/png",
                        "purpose": "any maskable",
                    },
                    {
                        "src": config.icon_512_url,
                        "sizes": "512x512",
                        "type": "image/png",
                        "purpose": "any maskable",
                    },
                ],
            }
            return web.json_response(
                manifest, content_type="application/manifest+json", headers=no_cache
            )

    class StandaloneShellView(HomeAssistantView):
        url = f"{base}/"
        name = f"api:{config.domain}:pwa:shell"
        requires_auth = False

        async def get(self, request: web.Request) -> web.Response:
            ok, _ctx, reason = await async_authenticate_pwa_request(
                hass, request, config
            )
            if not ok:
                return _auth_error_response(reason)
            entry_path = config.static_pwa_dir / config.entry_js
            entry_hash = (
                await hass.async_add_executor_job(_file_hash, entry_path) or "dev"
            )
            return web.Response(
                text=_build_shell_html(config, entry_hash),
                content_type="text/html",
                headers=no_cache,
            )

    class StandaloneSwView(HomeAssistantView):
        url = f"{base}/sw.js"
        name = f"api:{config.domain}:pwa:sw"
        requires_auth = False

        async def get(self, request: web.Request) -> web.Response:
            ok, _ctx, reason = await async_authenticate_pwa_request(
                hass, request, config
            )
            if not ok:
                return _auth_error_response(reason)
            sw_path = config.static_pwa_dir / "sw.js"
            if not await hass.async_add_executor_job(sw_path.is_file):
                return web.Response(
                    status=404, text="sw.js not built", headers=no_cache
                )
            body = await hass.async_add_executor_job(sw_path.read_text, "utf-8")
            headers = {**no_cache, "Service-Worker-Allowed": "/"}
            return web.Response(
                text=body, content_type="application/javascript", headers=headers
            )

    class StandaloneSessionView(HomeAssistantView):
        url = f"{base}/session"
        name = f"api:{config.domain}:pwa:session"
        requires_auth = False

        async def get(self, request: web.Request) -> web.Response:
            ok, ctx, reason = await async_authenticate_pwa_request(
                hass, request, config
            )
            if not ok or ctx is None:
                return _auth_error_response(reason)
            lang = getattr(getattr(hass, "config", None), "language", "en") or "en"
            return web.json_response(
                {
                    "ok": True,
                    "domain": config.domain,
                    "version": config.version,
                    "auth_mode": ctx["auth_mode"],
                    "user": _serialize_user(ctx.get("user"), ctx.get("claims") or {}),
                    "locale": {"language": lang},
                },
                headers=no_cache,
            )

    class StandaloneRpcView(HomeAssistantView):
        url = f"{base}/rpc"
        name = f"api:{config.domain}:pwa:rpc"
        requires_auth = False

        async def post(self, request: web.Request) -> web.Response:
            ok, ctx, reason = await async_authenticate_pwa_request(
                hass, request, config
            )
            if not ok or ctx is None:
                return _auth_error_response(reason)
            try:
                body = await request.json()
            except (ValueError, TypeError, UnicodeDecodeError):
                return web.json_response(
                    {
                        "ok": False,
                        "error": {
                            "code": "invalid_json",
                            "message": "Invalid JSON body",
                        },
                    },
                    status=400,
                    headers=no_cache,
                )
            if not isinstance(body, dict):
                return web.json_response(
                    {
                        "ok": False,
                        "error": {
                            "code": "invalid_payload",
                            "message": "Expected JSON object",
                        },
                    },
                    status=400,
                    headers=no_cache,
                )
            cmd = str(body.get("type") or "")
            if not cmd.startswith(config.ws_prefix):
                return web.json_response(
                    {
                        "ok": False,
                        "error": {
                            "code": "forbidden_command",
                            "message": f"Command not allowed: {cmd}",
                        },
                    },
                    status=403,
                    headers=no_cache,
                )
            handlers = hass.data.get("websocket_api", {})
            entry = handlers.get(cmd) if isinstance(handlers, dict) else None
            if entry is None:
                return web.json_response(
                    {
                        "ok": False,
                        "error": {
                            "code": "unknown_command",
                            "message": f"Unknown command: {cmd}",
                        },
                    },
                    status=404,
                    headers=no_cache,
                )
            handler, schema = entry
            msg = dict(body)
            msg.setdefault("id", 1)
            try:
                validated = schema(msg) if callable(schema) else msg
            except Exception as err:  # noqa: BLE001
                return web.json_response(
                    {
                        "ok": False,
                        "error": {"code": "invalid_format", "message": str(err)},
                    },
                    status=400,
                    headers=no_cache,
                )
            conn = _HttpWsBridgeConnection(hass, ctx.get("user"))
            try:
                res = handler(hass, conn, validated)
                if asyncio.iscoroutine(res):
                    await res
                success, payload = await asyncio.wait_for(conn.future, timeout=30.0)
            except TimeoutError:
                return web.json_response(
                    {
                        "ok": False,
                        "error": {"code": "timeout", "message": "Command timed out"},
                    },
                    status=504,
                    headers=no_cache,
                )
            except Exception as err:
                _LOGGER.exception("Standalone PWA RPC error for %s", cmd)
                return web.json_response(
                    {
                        "ok": False,
                        "error": {"code": "internal_error", "message": str(err)},
                    },
                    status=500,
                    headers=no_cache,
                )
            if success:
                return web.json_response(
                    {"ok": True, "result": payload}, headers=no_cache
                )
            return web.json_response(
                {"ok": False, "error": payload}, status=400, headers=no_cache
            )

    hass.http.register_view(StandaloneManifestView())
    hass.http.register_view(StandaloneShellView())
    hass.http.register_view(StandaloneSwView())
    hass.http.register_view(StandaloneSessionView())
    hass.http.register_view(StandaloneRpcView())


async def async_setup_standalone_pwa(
    hass: HomeAssistant,
    config: StandalonePwaConfig,
) -> None:
    """Register standalone PWA HTTP views once per HA process."""
    reg_key = f"{config.domain}_standalone_pwa_registered"
    if hass.data.get(reg_key) or getattr(hass, "http", None) is None:
        return
    mode = normalize_pwa_auth_mode(config.get_auth_mode(hass))
    if mode == PWA_AUTH_NONE:
        _LOGGER.warning(
            "Standalone PWA for %s is running with auth_mode=none (NOT RECOMMENDED). "
            "Enable 'oidc' or 'ingress_only' in integration options.",
            config.domain,
        )
    _register_views(hass, config)
    hass.data[reg_key] = True

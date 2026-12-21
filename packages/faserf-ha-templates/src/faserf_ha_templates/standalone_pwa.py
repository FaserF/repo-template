"""Reusable Standalone PWA & Configurable Auth (Ingress Only / OIDC / None) for HA integrations.

Serves a zero-chrome standalone HTML5 PWA shell, Web App Manifest, Service Worker,
session info endpoint, and HTTP JSON-RPC bridge dispatching allowlisted websocket_api
commands directly into Home Assistant's registered handlers.
"""

from __future__ import annotations

import asyncio
import logging
from typing import TYPE_CHECKING, Any, Final

from .standalone_pwa_assets import (
    NO_CACHE_HEADERS,
    StandalonePwaConfig,
    build_manifest_payload,
    build_pwa_asset_views,
    build_session_payload,
    read_sw_asset,
)
from .standalone_pwa_assets import _build_shell_html as _build_shell_html
from .standalone_pwa_assets import _file_hash as _file_hash
from .standalone_pwa_assets import _serialize_user as _serialize_user

if TYPE_CHECKING:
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


def normalize_pwa_auth_mode(raw: Any) -> str:
    """Return a valid auth mode string, defaulting safely to ingress_only."""
    val = str(raw or "").strip().lower()
    if val in VALID_PWA_AUTH_MODES:
        return val
    return PWA_AUTH_INGRESS_ONLY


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


def _register_views(hass: HomeAssistant, config: StandalonePwaConfig) -> None:
    from aiohttp import web
    from homeassistant.components.http import HomeAssistantView

    base = f"/api/{config.domain}/pwa"

    def _auth_error_response(reason: str) -> web.Response:
        status = 403 if reason in ("ingress_only", "forbidden_group") else 401
        return web.json_response(
            {
                "ok": False,
                "error": {"code": reason, "message": f"Access denied ({reason})"},
            },
            status=status,
            headers=NO_CACHE_HEADERS,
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
                build_session_payload(config, ctx, lang),
                headers=NO_CACHE_HEADERS,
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
                    headers=NO_CACHE_HEADERS,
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
                    headers=NO_CACHE_HEADERS,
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
                    headers=NO_CACHE_HEADERS,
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
                    headers=NO_CACHE_HEADERS,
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
                    headers=NO_CACHE_HEADERS,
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
                    headers=NO_CACHE_HEADERS,
                )
            except Exception as err:
                _LOGGER.exception("Standalone PWA RPC error for %s", cmd)
                return web.json_response(
                    {
                        "ok": False,
                        "error": {"code": "internal_error", "message": str(err)},
                    },
                    status=500,
                    headers=NO_CACHE_HEADERS,
                )
            if success:
                return web.json_response(
                    {"ok": True, "result": payload}, headers=NO_CACHE_HEADERS
                )
            return web.json_response(
                {"ok": False, "error": payload}, status=400, headers=NO_CACHE_HEADERS
            )

    for view in build_pwa_asset_views(
        hass,
        config,
        base=base,
        authenticate_fn=async_authenticate_pwa_request,
        auth_error_fn=_auth_error_response,
    ):
        hass.http.register_view(view)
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


__all__ = [
    "NO_CACHE_HEADERS",
    "OIDC_HEADER_NAMES",
    "PWA_AUTH_INGRESS_ONLY",
    "PWA_AUTH_NONE",
    "PWA_AUTH_OIDC",
    "VALID_PWA_AUTH_MODES",
    "StandalonePwaConfig",
    "async_authenticate_pwa_request",
    "async_setup_standalone_pwa",
    "build_manifest_payload",
    "build_pwa_asset_views",
    "build_session_payload",
    "normalize_pwa_auth_mode",
    "read_sw_asset",
]

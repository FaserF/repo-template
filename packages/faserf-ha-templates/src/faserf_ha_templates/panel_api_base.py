"""Shared Home Assistant HTTP panel API view helpers."""

from __future__ import annotations

from typing import Any

from aiohttp import web


def json_ok(data: Any = None, *, status: int = 200) -> web.Response:
    """Return standardized JSON success response."""
    return web.json_response({"ok": True, "data": data}, status=status)


def json_error(message: str, *, status: int = 400, code: str = "error") -> web.Response:
    """Return standardized JSON error response."""
    return web.json_response(
        {"ok": False, "error": {"code": code, "message": message}}, status=status
    )


async def read_json_body(request: web.Request) -> dict[str, Any]:
    """Safely parse a JSON object body from an aiohttp request."""
    try:
        payload = await request.json()
    except (ValueError, TypeError, UnicodeDecodeError):
        return {}
    return payload if isinstance(payload, dict) else {}


def require_ha_admin(request: web.Request) -> web.Response | None:
    """Return 403 Response if request is authenticated as a non-admin HA user."""
    user = request.get("hass_user")
    if user is None or not getattr(user, "is_admin", False):
        return json_error("Admin access required", status=403, code="forbidden")
    return None

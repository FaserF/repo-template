"""Shared Home Assistant WebSocket API helpers for FaserF integrations."""

from __future__ import annotations

from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from homeassistant.core import HomeAssistant


def ws_ok(data: Any = None) -> dict[str, Any]:
    """Standardized success payload for WebSocket commands."""
    return {"ok": True, "data": data}


def ws_error(code: str, message: str) -> dict[str, Any]:
    """Standardized error payload for WebSocket commands."""
    return {"ok": False, "error": {"code": code, "message": message}}


def get_entry_coordinator(
    hass: HomeAssistant,
    domain: str,
    entry_id: str | None = None,
) -> Any | None:
    """Resolve coordinator from hass.data[domain] by entry_id or first entry."""
    domain_data = hass.data.get(domain)
    if not isinstance(domain_data, dict) or not domain_data:
        return None
    if entry_id and entry_id in domain_data:
        item = domain_data[entry_id]
        return item.get("coordinator") if isinstance(item, dict) else item
    first = next(iter(domain_data.values()), None)
    return first.get("coordinator") if isinstance(first, dict) else first

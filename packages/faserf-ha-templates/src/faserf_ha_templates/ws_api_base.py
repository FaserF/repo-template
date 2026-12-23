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


def async_register_github_issues_ws(
    hass: HomeAssistant,
    domain: str,
    default_repo: str,
) -> None:
    """Register '<domain>/github_issues' WS proxy using local token -> Sentinel -> anonymous."""
    import voluptuous as vol
    from homeassistant.components import websocket_api

    from .github_api_base import async_github_api_get_json

    reg_key = f"_{domain}_github_issues_ws_registered"
    if hass.data.get(reg_key):
        return

    cmd_type = f"{domain}/github_issues"

    @websocket_api.websocket_command(
        {
            vol.Required("type"): cmd_type,
            vol.Optional("repo"): str,
            vol.Optional("per_page", default=8): int,
        }
    )
    @websocket_api.async_response
    async def _ws_github_issues(
        ws_hass: HomeAssistant,
        connection: websocket_api.ActiveConnection,
        msg: dict[str, Any],
    ) -> None:
        repo = str(msg.get("repo") or default_repo).strip()
        if not repo or "/" not in repo:
            connection.send_result(msg["id"], ws_ok([]))
            return
        per_page = max(1, min(int(msg.get("per_page", 8)), 50))
        entries = (
            ws_hass.config_entries.async_entries(domain)
            if hasattr(ws_hass, "config_entries")
            else []
        )
        entry = entries[0] if entries else None
        status, data, headers = await async_github_api_get_json(
            ws_hass,
            f"/repos/{repo}/issues?state=open&per_page={per_page}",
            entry=entry,
        )
        if status != 200 or not isinstance(data, list):
            connection.send_result(
                msg["id"],
                ws_error(f"http_{status}", f"GitHub API returned {status}"),
            )
            return
        issues = [
            item
            for item in data
            if isinstance(item, dict) and "pull_request" not in item
        ]
        connection.send_result(
            msg["id"],
            {
                "ok": True,
                "data": issues,
                "auth_source": headers.get("x-faserf-auth-source", "anonymous"),
            },
        )

    websocket_api.async_register_command(hass, _ws_github_issues)
    hass.data[reg_key] = True

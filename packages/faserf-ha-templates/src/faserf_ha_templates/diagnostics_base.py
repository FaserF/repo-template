"""Standardized redacted diagnostics template for Home Assistant 2026.12+ integrations."""

from __future__ import annotations

from typing import Any

from homeassistant.components.diagnostics import async_redact_data
from homeassistant.config_entries import ConfigEntry

DEFAULT_TO_REDACT = {
    "api_key",
    "token",
    "password",
    "secret",
    "cookie",
    "sp_dc",
    "url",
    "host",
    "ip_address",
    "webhook_url",
    "webhook_secret",
}
ISSUE_KEYS_TO_REDACT = {"error", "host", "ip", "token"}


def build_redacted_diagnostics(
    entry: ConfigEntry,
    *,
    coordinator_data: dict[str, Any] | None = None,
    extra: dict[str, Any] | None = None,
    redact_keys: set[str] | None = None,
) -> dict[str, Any]:
    """Return redacted diagnostics payload safe for sharing in GitHub issues."""
    keys = redact_keys or DEFAULT_TO_REDACT
    payload: dict[str, Any] = {
        "entry": async_redact_data(entry.as_dict(), keys),
        "data": async_redact_data(coordinator_data or {}, keys),
    }
    if extra:
        payload["extra"] = async_redact_data(extra, keys)
    return payload

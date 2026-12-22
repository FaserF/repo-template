"""Standardized redacted diagnostics template for Home Assistant 2026.12+ integrations."""

from __future__ import annotations

from typing import Any

from homeassistant.components.diagnostics import async_redact_data
from homeassistant.config_entries import ConfigEntry

DEFAULT_TO_REDACT: set[str] = {
    "api_key",
    "access_token",
    "refresh_token",
    "token",
    "password",
    "secret",
    "cookie",
    "sp_dc",
    "pin",
    "url",
    "host",
    "ip",
    "ip_address",
    "mac",
    "email",
    "username",
    "phone",
    "iban",
    "bic",
    "webhook_url",
    "webhook_secret",
}
ISSUE_KEYS_TO_REDACT: set[str] = {
    "error",
    "host",
    "ip",
    "ip_address",
    "mac",
    "token",
    "access_token",
    "refresh_token",
    "api_key",
    "password",
    "secret",
    "cookie",
    "email",
    "username",
    "phone",
    "pin",
    "iban",
    "bic",
}


def merge_redact_keys(*groups: set[str] | frozenset[str]) -> set[str]:
    """Merge default redaction keys with integration-specific sensitive keys."""
    merged: set[str] = set()
    for group in groups:
        merged.update(group)
    return merged


def build_redacted_diagnostics(
    entry: ConfigEntry,
    *,
    coordinator_data: dict[str, Any] | None = None,
    extra: dict[str, Any] | None = None,
    redact_keys: set[str] | None = None,
    log_buffer: Any | None = None,
    max_log_entries: int = 100,
) -> dict[str, Any]:
    """Return redacted diagnostics payload safe for sharing in GitHub issues."""
    keys = redact_keys or DEFAULT_TO_REDACT
    payload: dict[str, Any] = {
        "entry": async_redact_data(entry.as_dict(), keys),
        "data": async_redact_data(coordinator_data or {}, keys),
    }
    if extra:
        payload["extra"] = async_redact_data(extra, keys)
    if log_buffer is not None and hasattr(log_buffer, "query"):
        payload["logs"] = log_buffer.query(limit=max_log_entries)
    return payload

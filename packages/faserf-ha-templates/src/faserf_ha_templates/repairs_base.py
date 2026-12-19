"""Standardized HA 2026.12+ repair issue helpers with Starlight docs_url support."""

from __future__ import annotations

import inspect
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from homeassistant.core import HomeAssistant


def _supports_config_entry_id(create_issue_fn: Any) -> bool:
    try:
        return "config_entry_id" in inspect.signature(create_issue_fn).parameters
    except (TypeError, ValueError):
        return False


def async_create_repair_issue(
    hass: HomeAssistant,
    domain: str,
    issue_id: str,
    *,
    translation_key: str,
    translation_placeholders: dict[str, str] | None = None,
    config_entry_id: str | None = None,
    severity: Any = None,
    is_fixable: bool = False,
    is_persistent: bool = False,
    learn_more_url: str | None = None,
    data: dict[str, Any] | None = None,
) -> None:
    """Create a repair issue compatible with HA <2026.12 and 2026.12+."""
    from homeassistant.helpers import issue_registry as ir

    kwargs: dict[str, Any] = {
        "is_fixable": is_fixable,
        "is_persistent": is_persistent,
        "severity": severity if severity is not None else ir.IssueSeverity.WARNING,
        "translation_key": translation_key,
    }
    if translation_placeholders:
        kwargs["translation_placeholders"] = translation_placeholders
    if learn_more_url:
        kwargs["learn_more_url"] = learn_more_url
    if data is not None:
        kwargs["data"] = data
    if config_entry_id is not None and _supports_config_entry_id(ir.async_create_issue):
        kwargs["config_entry_id"] = config_entry_id

    ir.async_create_issue(hass, domain, issue_id, **kwargs)


def async_delete_repair_issue(
    hass: HomeAssistant,
    domain: str,
    issue_id: str,
) -> None:
    """Safely delete an existing repair issue."""
    from homeassistant.helpers import issue_registry as ir

    ir.async_delete_issue(hass, domain, issue_id)

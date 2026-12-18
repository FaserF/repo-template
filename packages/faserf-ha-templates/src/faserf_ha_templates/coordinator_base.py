"""Reusable Home Assistant DataUpdateCoordinator base with exponential backoff & WS reconnect."""

from __future__ import annotations

import inspect
import logging
from datetime import timedelta
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.core import HomeAssistant
from homeassistant.helpers import issue_registry as ir
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator

_SUPPORTS_ISSUE_CONFIG_ENTRY_ID = (
    "config_entry_id" in inspect.signature(ir.async_create_issue).parameters
)


def create_compat_issue(
    hass: HomeAssistant,
    entry: ConfigEntry | None,
    domain: str,
    issue_id: str,
    **kwargs: Any,
) -> None:
    """Create a repair issue compatible with Home Assistant versions before and after 2026.12."""
    if _SUPPORTS_ISSUE_CONFIG_ENTRY_ID and entry is not None:
        kwargs["config_entry_id"] = entry.entry_id
    ir.async_create_issue(hass, domain, issue_id, **kwargs)


class BackoffCoordinator(DataUpdateCoordinator[dict[str, Any]]):  # type: ignore[misc]
    """DataUpdateCoordinator supporting exponential backoff on unreachable errors."""

    def __init__(
        self,
        hass: HomeAssistant,
        logger: logging.Logger,
        *,
        entry: ConfigEntry,
        name: str,
        update_interval: timedelta,
        min_backoff_sec: int = 5,
        max_backoff_sec: int = 300,
    ) -> None:
        super().__init__(
            hass,
            logger,
            config_entry=entry,
            name=name,
            update_interval=update_interval,
        )
        self._normal_interval = update_interval
        self._unreachable_count = 0
        self._min_backoff_sec = min_backoff_sec
        self._max_backoff_sec = max_backoff_sec

    def record_success(self) -> None:
        """Reset backoff counter and restore normal polling interval."""
        if self._unreachable_count > 0:
            self._unreachable_count = 0
            self.update_interval = self._normal_interval

    def record_unreachable(self) -> int:
        """Increment failure counter and apply bounded exponential backoff."""
        self._unreachable_count += 1
        backoff = min(
            self._min_backoff_sec * (2 ** min(self._unreachable_count - 1, 6)),
            self._max_backoff_sec,
        )
        self.update_interval = timedelta(seconds=backoff)
        return backoff

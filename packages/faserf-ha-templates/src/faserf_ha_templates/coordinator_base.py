"""Reusable Home Assistant DataUpdateCoordinator base with fast boot, backoff, & auth breaker."""

from __future__ import annotations

import asyncio
import inspect
import logging
import threading
from datetime import timedelta
from typing import Any

from homeassistant.config_entries import ConfigEntry
from homeassistant.const import EVENT_HOMEASSISTANT_STARTED
from homeassistant.core import HomeAssistant
from homeassistant.helpers import issue_registry as ir
from homeassistant.helpers.update_coordinator import DataUpdateCoordinator, UpdateFailed

try:
    from homeassistant.helpers.update_coordinator import (  # type: ignore[attr-defined]
        UpdateFailedUnreachable,
    )
except ImportError:
    UpdateFailedUnreachable = UpdateFailed  # type: ignore[assignment,misc]

_SUPPORTS_ISSUE_CONFIG_ENTRY_ID = (
    "config_entry_id" in inspect.signature(ir.async_create_issue).parameters
)

DEFAULT_REQUEST_TIMEOUT_SEC = 15.0
DEFAULT_STARTUP_TIMEOUT_SEC = 8.0
DEFAULT_MIN_BACKOFF_SEC = 5
DEFAULT_MAX_BACKOFF_SEC = 300


def format_exception_message(exc: BaseException) -> str:
    """Return a non-empty diagnostic message for an exception."""
    msg = str(exc).strip()
    return msg if msg else type(exc).__name__


def get_runtime_option(
    entry: ConfigEntry | None,
    key: str,
    default: float,
    *,
    minimum: float | None = None,
    maximum: float | None = None,
) -> float:
    """Read a numeric tuning option from entry.options -> entry.data -> default."""
    raw: Any = default
    if entry is not None:
        if key in entry.options:
            raw = entry.options[key]
        elif key in entry.data:
            raw = entry.data[key]
    try:
        value = float(raw)
    except (TypeError, ValueError):
        value = float(default)
    if minimum is not None:
        value = max(minimum, value)
    if maximum is not None:
        value = min(maximum, value)
    return value


def _call_on_event_loop(hass: HomeAssistant, fn: Any) -> None:
    loop = getattr(hass, "loop", None)
    loop_thread_id = getattr(loop, "_thread_id", None) if loop is not None else None
    if loop is None or (
        loop_thread_id is not None and threading.get_ident() == loop_thread_id
    ):
        fn()
        return
    if hasattr(loop, "call_soon_threadsafe"):
        loop.call_soon_threadsafe(fn)
    else:
        fn()


def create_compat_issue(
    hass: HomeAssistant,
    entry: ConfigEntry | None,
    domain: str,
    issue_id: str,
    **kwargs: Any,
) -> None:
    """Create a repair issue thread-safely, compatible with HA <2026.12 and 2026.12+."""
    if _SUPPORTS_ISSUE_CONFIG_ENTRY_ID and entry is not None:
        kwargs["config_entry_id"] = entry.entry_id
    _call_on_event_loop(
        hass,
        lambda: ir.async_create_issue(hass, domain, issue_id, **kwargs),
    )


def delete_compat_issue(
    hass: HomeAssistant,
    domain: str,
    issue_id: str,
) -> None:
    """Delete a repair issue thread-safely."""
    _call_on_event_loop(
        hass,
        lambda: ir.async_delete_issue(hass, domain, issue_id),
    )


class BackoffCoordinator(DataUpdateCoordinator[dict[str, Any]]):  # type: ignore[misc]
    """DataUpdateCoordinator with configurable timeouts, backoff, fast boot, & auth circuit breaker."""

    def __init__(
        self,
        hass: HomeAssistant,
        logger: logging.Logger,
        *,
        entry: ConfigEntry,
        name: str,
        update_interval: timedelta,
        min_backoff_sec: int = DEFAULT_MIN_BACKOFF_SEC,
        max_backoff_sec: int = DEFAULT_MAX_BACKOFF_SEC,
        request_timeout_sec: float | None = None,
        startup_timeout_sec: float | None = None,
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
        self._min_backoff_sec = int(
            get_runtime_option(
                entry, "min_backoff", min_backoff_sec, minimum=1, maximum=3600
            )
        )
        self._max_backoff_sec = int(
            get_runtime_option(
                entry,
                "max_backoff",
                max_backoff_sec,
                minimum=self._min_backoff_sec,
                maximum=86400,
            )
        )
        self.request_timeout_sec = get_runtime_option(
            entry,
            "request_timeout",
            request_timeout_sec
            if request_timeout_sec is not None
            else DEFAULT_REQUEST_TIMEOUT_SEC,
            minimum=1.0,
            maximum=120.0,
        )
        self.startup_timeout_sec = get_runtime_option(
            entry,
            "startup_timeout",
            startup_timeout_sec
            if startup_timeout_sec is not None
            else DEFAULT_STARTUP_TIMEOUT_SEC,
            minimum=1.0,
            maximum=60.0,
        )
        self._auth_failed = False
        self._auth_failed_reason = ""

    @property
    def auth_failed(self) -> bool:
        """Return True when polling/keepalives are paused due to rejected credentials."""
        return self._auth_failed

    @property
    def auth_failed_reason(self) -> str:
        """Return the last authentication failure reason."""
        return self._auth_failed_reason

    def mark_auth_failed(self, reason: str) -> bool:
        """Trip the auth circuit breaker. Returns True only on the transition into failure."""
        was_failed = self._auth_failed
        self._auth_failed = True
        self._auth_failed_reason = reason or "authentication_failed"
        return not was_failed

    def clear_auth_failed(self) -> None:
        """Reset the auth circuit breaker after successful re-authentication."""
        self._auth_failed = False
        self._auth_failed_reason = ""

    def record_success(self) -> None:
        """Reset backoff counter, clear auth failure flag, and restore normal polling interval."""
        self._auth_failed = False
        self._auth_failed_reason = ""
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

    async def async_fast_first_refresh(
        self,
        *,
        startup_timeout: float | None = None,
        schedule_deferred_refresh: bool = True,
    ) -> bool:
        """Run a bounded first refresh so slow upstreams never stall Home Assistant startup.

        Returns True if data refreshed within the budget, False if deferred.
        """
        budget = (
            startup_timeout if startup_timeout is not None else self.startup_timeout_sec
        )
        try:
            await asyncio.wait_for(
                self.async_config_entry_first_refresh(), timeout=budget
            )
            return True
        except TimeoutError:
            self.logger.info(
                "%s initial refresh exceeded %.1fs budget; proceeding with startup and deferring refresh",
                self.name,
                budget,
            )
            if schedule_deferred_refresh and hasattr(self.hass, "bus"):

                async def _deferred_refresh(_event: Any = None) -> None:
                    await self.async_request_refresh()

                self.hass.bus.async_listen_once(
                    EVENT_HOMEASSISTANT_STARTED, _deferred_refresh
                )
            return False

    def is_transient_startup_503(self, status_code: int, max_attempts: int = 3) -> bool:
        """Return True if a 503 during initial startup grace window should retry quietly."""
        return status_code == 503 and self._unreachable_count < max_attempts

    async def async_export_diagnostics_backup(self) -> dict[str, Any]:
        """Export a redacted state snapshot suitable for HA diagnostics or backup hooks."""
        return {
            "name": self.name,
            "unreachable_count": self._unreachable_count,
            "auth_failed": self._auth_failed,
            "auth_failed_reason": self._auth_failed_reason,
            "update_interval_s": (
                self.update_interval.total_seconds()
                if self.update_interval is not None
                else None
            ),
            "has_data": self.data is not None,
        }


__all__ = [
    "DEFAULT_MAX_BACKOFF_SEC",
    "DEFAULT_MIN_BACKOFF_SEC",
    "DEFAULT_REQUEST_TIMEOUT_SEC",
    "DEFAULT_STARTUP_TIMEOUT_SEC",
    "BackoffCoordinator",
    "UpdateFailed",
    "UpdateFailedUnreachable",
    "create_compat_issue",
    "delete_compat_issue",
    "format_exception_message",
    "get_runtime_option",
]

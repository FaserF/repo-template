"""Standardized HA 2026.12+ repair issue helpers with event-loop thread safety."""

from __future__ import annotations

import asyncio
import inspect
import threading
from collections.abc import Callable
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from homeassistant.core import HomeAssistant


def _supports_config_entry_id(create_issue_fn: Any) -> bool:
    try:
        return "config_entry_id" in inspect.signature(create_issue_fn).parameters
    except (TypeError, ValueError):
        return False


def _is_on_event_loop(hass: Any) -> bool:
    """Return True when executing on Home Assistant's event-loop thread."""
    loop = getattr(hass, "loop", None)
    if loop is None:
        return True
    loop_thread_id = getattr(loop, "_thread_id", None)
    if loop_thread_id is not None:
        return bool(threading.get_ident() == loop_thread_id)
    try:
        return asyncio.get_running_loop() is loop
    except RuntimeError:
        return False


def _dispatch_on_loop(hass: Any, fn: Callable[[], Any]) -> None:
    """Invoke ``fn`` immediately on the event loop or schedule thread-safely."""
    if _is_on_event_loop(hass):
        fn()
        return
    loop = getattr(hass, "loop", None)
    if loop is not None and hasattr(loop, "call_soon_threadsafe"):
        loop.call_soon_threadsafe(fn)
    elif hasattr(hass, "add_job"):
        hass.add_job(fn)
    else:
        fn()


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
    """Create a repair issue safely from any thread, compatible with HA <2026.12 and 2026.12+."""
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

    _dispatch_on_loop(
        hass,
        lambda: ir.async_create_issue(hass, domain, issue_id, **kwargs),
    )


def async_delete_repair_issue(
    hass: HomeAssistant,
    domain: str,
    issue_id: str,
) -> None:
    """Safely delete an existing repair issue from any thread."""
    from homeassistant.helpers import issue_registry as ir

    _dispatch_on_loop(
        hass,
        lambda: ir.async_delete_issue(hass, domain, issue_id),
    )


def async_create_auth_expired_issue(
    hass: HomeAssistant,
    domain: str,
    entry_id: str,
    *,
    issue_id: str | None = None,
    translation_key: str = "auth_expired",
    translation_placeholders: dict[str, str] | None = None,
    learn_more_url: str | None = None,
    data: dict[str, Any] | None = None,
) -> None:
    """Create a fixable authentication-expired repair issue (HA 2026.12+ safe)."""
    resolved_id = issue_id or f"auth_expired_{entry_id}"
    payload: dict[str, Any] = {"entry_id": entry_id, "domain": domain}
    if data:
        payload.update(data)
    async_create_repair_issue(
        hass,
        domain,
        resolved_id,
        translation_key=translation_key,
        translation_placeholders=translation_placeholders,
        config_entry_id=entry_id,
        is_fixable=True,
        is_persistent=True,
        learn_more_url=learn_more_url,
        data=payload,
    )


def build_auth_expired_repair_flow_class() -> type[Any]:
    """Return a reusable RepairsFlow subclass for fixable auth_expired issues."""
    from homeassistant.components.repairs import RepairsFlow

    class AuthExpiredRepairFlow(RepairsFlow):
        """Actionable repair flow allowing immediate re-auth, retry, or dismissal."""

        async def async_step_init(
            self, user_input: dict[str, Any] | None = None
        ) -> Any:
            """Show action menu for the expired authentication repair."""
            return self.async_show_menu(
                step_id="init",
                menu_options=["reauth", "retry", "dismiss"],
                description_placeholders={
                    "store": str((self.data or {}).get("store", "")),
                    "error": str((self.data or {}).get("error", "")),
                },
            )

        async def async_step_reauth(
            self, user_input: dict[str, Any] | None = None
        ) -> Any:
            """Trigger the integration's native config-entry re-auth flow."""
            entry_id = str((self.data or {}).get("entry_id", ""))
            entry = (
                self.hass.config_entries.async_get_entry(entry_id) if entry_id else None
            )
            if entry is not None and hasattr(entry, "async_start_reauth"):
                entry.async_start_reauth(self.hass)
                return self.async_create_entry(data={})
            return self.async_show_form(step_id="reauth", data_schema=None)

        async def async_step_retry(
            self, user_input: dict[str, Any] | None = None
        ) -> Any:
            """Refresh coordinator/entry and clear the repair if authentication recovered."""
            entry_id = str((self.data or {}).get("entry_id", ""))
            domain = str((self.data or {}).get("domain", self.handler))
            if entry_id:
                await self.hass.config_entries.async_reload(entry_id)
                if self.issue_id:
                    async_delete_repair_issue(self.hass, domain, self.issue_id)
            return self.async_create_entry(data={})

        async def async_step_dismiss(
            self, user_input: dict[str, Any] | None = None
        ) -> Any:
            """Dismiss the repair issue without modifying credentials."""
            domain = str((self.data or {}).get("domain", self.handler))
            if self.issue_id:
                async_delete_repair_issue(self.hass, domain, self.issue_id)
            return self.async_create_entry(data={})

    return AuthExpiredRepairFlow


async def async_build_auth_repair_flow(
    hass: HomeAssistant,
    issue_id: str,
    data: dict[str, Any] | None,
) -> Any:
    """Factory returning an AuthExpiredRepairFlow instance."""
    del hass, issue_id, data
    cls = build_auth_expired_repair_flow_class()
    return cls()


def async_create_reauth_issue(
    hass: HomeAssistant,
    domain: str,
    entry_id: str,
    *,
    status_code: int = 401,
    reason: str = "Authentication required",
    translation_key: str = "auth_renewal_required",
    learn_more_url: str | None = None,
) -> None:
    """Create a standardized HTTP 401/403 reauth repair issue for an entry."""
    async_create_auth_expired_issue(
        hass,
        domain,
        entry_id,
        issue_id=f"auth_renewal_required_{entry_id}",
        translation_key=translation_key,
        translation_placeholders={"status_code": str(status_code), "error": reason},
        learn_more_url=learn_more_url,
        data={"status_code": status_code, "error": reason},
    )


def async_clear_reauth_issue(
    hass: HomeAssistant,
    domain: str,
    entry_id: str,
    *,
    extra_issue_ids: tuple[str, ...] = (),
) -> None:
    """Clear standard reauth / auth_expired repair issues once auth recovers."""
    for issue_id in (
        f"auth_renewal_required_{entry_id}",
        f"auth_expired_{entry_id}",
        *extra_issue_ids,
    ):
        async_delete_repair_issue(hass, domain, issue_id)


def sync_addon_lifecycle_repair(
    hass: HomeAssistant,
    domain: str,
    entry_id: str,
    *,
    addon_name: str,
    addon_slug: str,
    state: str,
    learn_more_url: str | None = None,
) -> None:
    """Create or auto-clear a single Repair issue reflecting a paired add-on's state.

    Keeps the config entry registered cleanly without error-log spam when an add-on
    is intentionally stopped (e.g., Paseo Edge Add-on) and clears immediately once
    the add-on reports ``started``.
    """
    issue_id = f"addon_stopped_{entry_id}"
    norm_state = (state or "unknown").strip().lower()
    if norm_state in {"stopped", "error", "missing"}:
        async_create_repair_issue(
            hass,
            domain,
            issue_id,
            translation_key="addon_stopped",
            translation_placeholders={
                "addon_name": addon_name or addon_slug,
                "addon_slug": addon_slug,
                "state": norm_state,
            },
            config_entry_id=entry_id,
            is_fixable=False,
            is_persistent=False,
            learn_more_url=learn_more_url,
            data={
                "entry_id": entry_id,
                "domain": domain,
                "addon_slug": addon_slug,
                "state": norm_state,
            },
        )
    elif norm_state == "started":
        async_delete_repair_issue(hass, domain, issue_id)

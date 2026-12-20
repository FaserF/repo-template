"""Shared entity DeviceInfo, attribute hygiene, restore, & stale-pruning helpers for FaserF HA integrations."""

from __future__ import annotations

import time
from typing import Any
from urllib.parse import urlencode

PLACEHOLDER_ATTRIBUTE_STRINGS: frozenset[str] = frozenset(
    {"unknown", "unavailable", "none", "null", "n/a"}
)

DEFAULT_STALE_ENTITY_TTL_HOURS = 24.0


def build_panel_deep_link(
    panel_url_path: str,
    *,
    tab: str | None = None,
    config_entry_id: str | None = None,
    params: dict[str, str] | None = None,
) -> str:
    """Build a Home Assistant app deep link pointing to a custom panel tab/entry."""
    slug = panel_url_path.strip("/")
    query: dict[str, str] = {}
    if tab:
        query["tab"] = tab
    if config_entry_id:
        query["config_entry"] = config_entry_id
    if params:
        for key, value in params.items():
            if value:
                query[key] = value
    if query:
        return f"homeassistant://navigate/{slug}?{urlencode(query)}"
    return f"homeassistant://navigate/{slug}"


def build_device_info(
    *,
    domain: str,
    identifier: str,
    name: str,
    manufacturer: str = "FaserF",
    model: str | None = None,
    sw_version: str | None = None,
    configuration_url: str | None = None,
    docs_url: str | None = None,
    panel_url_path: str | None = None,
    config_entry_id: str | None = None,
    panel_tab: str = "settings",
    entry_type: Any = None,
) -> dict[str, Any]:
    """Build a Home Assistant DeviceInfo dict with panel deep-link or docs fallback URL."""
    info: dict[str, Any] = {
        "identifiers": {(domain, identifier)},
        "name": name,
        "manufacturer": manufacturer,
    }
    if model:
        info["model"] = model
    if sw_version:
        info["sw_version"] = sw_version
    url = (
        configuration_url
        or (
            build_panel_deep_link(
                panel_url_path, tab=panel_tab, config_entry_id=config_entry_id
            )
            if panel_url_path
            else None
        )
        or docs_url
    )
    if url:
        info["configuration_url"] = url
    if entry_type is not None:
        info["entry_type"] = entry_type
    return info


def should_keep_empty_attributes(entry: Any) -> bool:
    """Return True when the user enabled debug retention of empty/placeholder attributes."""
    if entry is None:
        return False
    options = getattr(entry, "options", None) or {}
    return bool(options.get("keep_empty_attributes", False))


def clean_attributes(
    attrs: dict[str, Any] | None,
    *,
    keep_empty: bool = False,
    extra_placeholders: set[str] | frozenset[str] | None = None,
) -> dict[str, Any]:
    """Return attribute dict omitting ``None`` and placeholder strings unless ``keep_empty=True``."""
    if not attrs:
        return {}
    if keep_empty:
        return dict(attrs)
    blocked = (
        PLACEHOLDER_ATTRIBUTE_STRINGS | {s.strip().lower() for s in extra_placeholders}
        if extra_placeholders
        else PLACEHOLDER_ATTRIBUTE_STRINGS
    )
    cleaned: dict[str, Any] = {}
    for key, value in attrs.items():
        if value is None:
            continue
        if isinstance(value, str) and value.strip().lower() in blocked:
            continue
        cleaned[key] = value
    return cleaned


def async_prune_stale_entities(
    hass: Any,
    entry: Any,
    domain: str,
    active_unique_ids: set[str],
    *,
    tracked_prefixes: tuple[str, ...] = (),
    ttl_hours: float = DEFAULT_STALE_ENTITY_TTL_HOURS,
    enabled: bool = True,
) -> list[str]:
    """Remove dynamic entity registry entries absent longer than the configured TTL.

    Respects ``entry.options["prune_stale_entities"]`` and
    ``entry.options["stale_entity_ttl_hours"]``.
    """
    if hass is None or entry is None:
        return []
    options = getattr(entry, "options", None) or {}
    if not bool(options.get("prune_stale_entities", enabled)):
        return []
    try:
        effective_ttl_hours = max(
            0.0, float(options.get("stale_entity_ttl_hours", ttl_hours))
        )
    except (TypeError, ValueError):
        effective_ttl_hours = ttl_hours

    from homeassistant.helpers import entity_registry as er

    registry = er.async_get(hass)
    entry_id = entry.entry_id
    now = time.time()
    ttl_seconds = effective_ttl_hours * 3600.0

    hass_data = getattr(hass, "data", None)
    seen_map: dict[str, float] = {}
    if isinstance(hass_data, dict):
        seen_map = (
            hass_data.setdefault(domain, {})
            .setdefault("_entity_last_seen", {})
            .setdefault(entry_id, {})
        )

    for uid in active_unique_ids:
        seen_map[uid] = now

    removed: list[str] = []
    for reg_entry in list(er.async_entries_for_config_entry(registry, entry_id)):
        uid = getattr(reg_entry, "unique_id", "") or ""
        if tracked_prefixes and not uid.startswith(tracked_prefixes):
            continue
        if uid in active_unique_ids:
            continue
        last_seen = seen_map.setdefault(uid, now)
        if ttl_seconds <= 0.0 or (now - last_seen) >= ttl_seconds:
            registry.async_remove(reg_entry.entity_id)
            seen_map.pop(uid, None)
            removed.append(reg_entry.entity_id)
    return removed


class RestoreCoordinatorMixin:
    """Mixin implementing strict HA Core restore semantics across restarts.

    Restores last-known valid state and cleaned attributes until the coordinator
    completes its first live refresh; once live polling has run, availability
    delegates honestly to ``coordinator.last_update_success``.
    """

    _restored_state: str | None = None
    _restored_attrs: dict[str, Any] | None = None

    async def async_added_to_hass(self) -> None:
        """Restore last valid state across HA restarts."""
        super_added = getattr(super(), "async_added_to_hass", None)
        if super_added is not None:
            await super_added()
        get_last_state = getattr(self, "async_get_last_state", None)
        if get_last_state is None:
            return
        last_state = await get_last_state()
        if last_state is None:
            return
        if last_state.state not in (None, "unknown", "unavailable"):
            self._restored_state = str(last_state.state)
            self._restored_attrs = clean_attributes(
                dict(getattr(last_state, "attributes", {}) or {})
            )

    @property
    def available(self) -> bool:
        """Return True while awaiting first refresh with restored state, else coordinator status."""
        coordinator = getattr(self, "coordinator", None)
        if coordinator is not None:
            first_done = bool(getattr(coordinator, "_first_refresh_attempted", False))
            if (
                not first_done
                and not getattr(coordinator, "data", None)
                and self._restored_state is not None
            ):
                return True
            return bool(getattr(coordinator, "last_update_success", True))
        return bool(getattr(super(), "available", True))


__all__ = [
    "DEFAULT_STALE_ENTITY_TTL_HOURS",
    "PLACEHOLDER_ATTRIBUTE_STRINGS",
    "RestoreCoordinatorMixin",
    "async_prune_stale_entities",
    "build_device_info",
    "build_panel_deep_link",
    "clean_attributes",
    "should_keep_empty_attributes",
]

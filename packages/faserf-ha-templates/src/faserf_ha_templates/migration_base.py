"""Centralized legacy config-entry migration and Marketplace cleanup helpers."""

from __future__ import annotations

import asyncio
import logging
from collections.abc import Callable, Iterable
from typing import TYPE_CHECKING, Any

if TYPE_CHECKING:
    from homeassistant.config_entries import ConfigEntry
    from homeassistant.core import HomeAssistant

_LOGGER = logging.getLogger(__name__)


def _iter_marketplace_repos(repos: object) -> list[object]:
    """Return repository objects from dict or MarketplaceRepositories manager."""
    if isinstance(repos, dict):
        return list(repos.values())
    list_all = getattr(repos, "list_all", None)
    if callable(list_all):
        return list(list_all() or [])
    if isinstance(list_all, (list, tuple, set)):
        return list(list_all)
    return []


def _get_marketplace_managers(hass: HomeAssistant) -> list[tuple[str, object]]:
    """Return active Marketplace/HACS manager objects from hass.data or runtime_data."""
    managers: list[tuple[str, object]] = []
    for domain in ("marketplace", "hacs"):
        if (mgr := hass.data.get(domain)) is not None:
            managers.append((domain, mgr))
        for ce in hass.config_entries.async_entries(domain):
            if (rd := getattr(ce, "runtime_data", None)) is not None:
                managers.append((domain, rd))
    return managers


async def _async_wait_for_marketplace(
    hass: HomeAssistant, *, max_polls: int = 12, poll_seconds: float = 5.0
) -> None:
    """Wait for HA startup and Marketplace/HACS manager initialization."""
    from homeassistant.const import EVENT_HOMEASSISTANT_STARTED

    if not hass.is_running:
        started = asyncio.Event()
        hass.bus.async_listen_once(
            EVENT_HOMEASSISTANT_STARTED, lambda _ev: started.set()
        )
        try:
            await asyncio.wait_for(started.wait(), timeout=180)
        except TimeoutError:
            return
    for _ in range(max_polls):
        if _get_marketplace_managers(hass):
            return
        await asyncio.sleep(poll_seconds)


async def async_cleanup_legacy_marketplace_repos(
    hass: HomeAssistant,
    legacy_repos: Iterable[str],
    *,
    ensure_repo: str | None = None,
    wait_for_startup: bool = True,
) -> bool:
    """Uninstall/remove legacy repositories from HA Marketplace/HACS safely."""
    legacy_set = {r.strip().lower() for r in legacy_repos if r and r.strip()}
    if not legacy_set and not ensure_repo:
        return False

    if wait_for_startup:
        await _async_wait_for_marketplace(hass)

    changed_any = False
    for domain, manager in _get_marketplace_managers(hass):
        changed = False
        repos = _iter_marketplace_repos(getattr(manager, "repositories", None))
        for repo_obj in repos:
            full_name = (
                getattr(getattr(repo_obj, "data", None), "full_name", "") or ""
            ).lower()
            if full_name not in legacy_set:
                continue
            try:
                if getattr(getattr(repo_obj, "data", None), "installed", False):
                    uninstall_fn = getattr(repo_obj, "uninstall", None)
                    if callable(uninstall_fn):
                        await uninstall_fn()
                        changed = True
                remove_fn = getattr(repo_obj, "remove", None)
                if callable(remove_fn):
                    remove_fn()
                    changed = True
                _LOGGER.info("Removed legacy repository %s from %s", full_name, domain)
            except Exception as err:  # noqa: BLE001
                _LOGGER.warning(
                    "Could not remove legacy repo %s from %s: %s",
                    full_name,
                    domain,
                    err,
                )

        if ensure_repo:
            already = any(
                (getattr(getattr(r, "data", None), "full_name", "") or "").lower()
                == ensure_repo.lower()
                for r in repos
            )
            if not already:
                register_fn = getattr(manager, "async_register_repository", None)
                if callable(register_fn):
                    try:
                        await register_fn(ensure_repo, "integration")
                        changed = True
                    except Exception as err:  # noqa: BLE001
                        _LOGGER.debug(
                            "Could not register %s in %s: %s",
                            ensure_repo,
                            domain,
                            err,
                        )

        if changed:
            save_fn = getattr(manager, "async_save_to_store", None)
            if callable(save_fn):
                try:
                    await save_fn()
                except Exception as err:  # noqa: BLE001
                    _LOGGER.debug("Could not persist %s store: %s", domain, err)
            changed_any = True

    return changed_any


async def _load_legacy_store_data(
    hass: HomeAssistant, domain: str, entry_id: str
) -> dict[str, Any]:
    """Load optional token/cache store from a legacy integration."""
    from homeassistant.helpers import storage

    for key in (f"{domain}_tokens_{entry_id}", f"{domain}_{entry_id}"):
        try:
            store: storage.Store[dict[str, Any]] = storage.Store(hass, 1, key)
            loaded = await store.async_load()
            if isinstance(loaded, dict):
                return loaded
        except Exception as err:  # noqa: BLE001
            _LOGGER.debug("Skipping legacy store %s: %s", key, err)
    return {}


async def _apply_cleanup(
    hass: HomeAssistant, entry: ConfigEntry, cleanup_mode: str
) -> None:
    """Apply configured cleanup action ('remove', 'disable', or 'keep')."""
    from homeassistant.config_entries import ConfigEntryDisabler

    if cleanup_mode == "remove":
        await hass.config_entries.async_remove(entry.entry_id)
    elif cleanup_mode == "disable":
        await hass.config_entries.async_set_disabled_by(
            entry.entry_id, ConfigEntryDisabler.USER
        )


async def async_migrate_legacy_domain_entries(
    hass: HomeAssistant,
    *,
    target_domain: str,
    domain_to_provider: dict[str, str],
    dedup_fn: Callable[[str, dict[str, Any]], str],
    provider_type_key: str = "provider_type",
    migrated_from_key: str = "migrated_from",
    cleanup_mode: str = "remove",
    load_legacy_store: bool = True,
    create_repair_issue: bool = True,
    issue_id: str = "legacy_entries_migrated",
    issue_translation_key: str = "legacy_entries_migrated",
) -> dict[str, list[str]]:
    """Migrate active config entries from legacy domains into ``target_domain`` once.

    Returns ``{"migrated": [...], "deduplicated": [...], "failed": [...]}``.
    """
    from homeassistant.helpers import issue_registry as ir

    flag_key = "_legacy_entries_migrated"
    domain_data = hass.data.setdefault(target_domain, {})
    if domain_data.get(flag_key):
        return {"migrated": [], "deduplicated": [], "failed": []}
    domain_data[flag_key] = True

    mode = cleanup_mode if cleanup_mode in ("remove", "disable", "keep") else "remove"
    existing_keys: set[str] = {
        dedup_fn(
            str(e.data.get(provider_type_key, "")),
            dict(e.data or {}),
        )
        for e in hass.config_entries.async_entries(target_domain)
    }

    migrated: list[str] = []
    deduplicated: list[str] = []
    failed: list[str] = []

    for legacy_domain, provider_type in domain_to_provider.items():
        if legacy_domain == target_domain:
            continue
        entries = [
            e
            for e in hass.config_entries.async_entries(legacy_domain)
            if e.disabled_by is None
        ]
        for entry in entries:
            data = dict(entry.data or {})
            options = dict(entry.options or {})
            key = dedup_fn(provider_type, data)
            if key in existing_keys:
                _LOGGER.info(
                    "Cleaning up duplicate legacy %s entry %s (%s)",
                    legacy_domain,
                    entry.entry_id,
                    mode,
                )
                try:
                    await _apply_cleanup(hass, entry, mode)
                    deduplicated.append(f"{legacy_domain}:{entry.entry_id}")
                except Exception as err:  # noqa: BLE001
                    _LOGGER.warning(
                        "Failed duplicate cleanup for %s (%s): %s",
                        legacy_domain,
                        entry.entry_id,
                        err,
                    )
                continue

            if load_legacy_store:
                legacy_cache = await _load_legacy_store_data(
                    hass, legacy_domain, entry.entry_id
                )
                if legacy_cache and "refresh_token" in legacy_cache:
                    data.setdefault("refresh_token", legacy_cache["refresh_token"])

            data[provider_type_key] = provider_type
            data[migrated_from_key] = f"{legacy_domain}:{entry.entry_id}"
            title = entry.title or f"{provider_type.upper()} (Migrated)"

            try:
                result = await hass.config_entries.flow.async_init(
                    target_domain,
                    context={"source": "import"},
                    data={
                        "title": title,
                        "data": data,
                        "options": options,
                        "unique_id": getattr(entry, "unique_id", None),
                    },
                )
                if isinstance(result, dict) and result.get("type") not in (
                    "create_entry",
                    None,
                ):
                    failed.append(f"{legacy_domain}:{entry.entry_id}")
                    _LOGGER.warning(
                        "Import flow returned %s for %s (%s)",
                        result.get("type"),
                        legacy_domain,
                        entry.entry_id,
                    )
                    continue
                existing_keys.add(key)
                migrated.append(f"{legacy_domain} ({title})")
                await _apply_cleanup(hass, entry, mode)
            except Exception as err:  # noqa: BLE001
                failed.append(f"{legacy_domain}:{entry.entry_id}")
                _LOGGER.warning(
                    "Failed to migrate legacy %s entry %s: %s",
                    legacy_domain,
                    entry.entry_id,
                    err,
                )

    if migrated and create_repair_issue:
        ir.async_create_issue(
            hass,
            target_domain,
            issue_id,
            is_fixable=False,
            severity=ir.IssueSeverity.WARNING,
            translation_key=issue_translation_key,
            translation_placeholders={
                "count": str(len(migrated)),
                "sources": ", ".join(migrated[:8]),
            },
        )
        _LOGGER.info(
            "Migrated %d legacy entries into %s (cleanup=%s): %s",
            len(migrated),
            target_domain,
            mode,
            ", ".join(migrated),
        )
    return {"migrated": migrated, "deduplicated": deduplicated, "failed": failed}

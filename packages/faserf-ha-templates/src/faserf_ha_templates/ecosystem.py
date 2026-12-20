"""Unified FaserF ecosystem peer discovery and native HA Sentinel hook."""

from __future__ import annotations

import logging
from collections.abc import Callable, Iterable
from typing import TYPE_CHECKING, Any

from .ha_sentinel_discovery import async_register_with_ha_sentinel

if TYPE_CHECKING:
    from homeassistant.config_entries import ConfigEntry
    from homeassistant.core import HomeAssistant

_LOGGER = logging.getLogger(__name__)

ECOSYSTEM_KEY = "faserf_ecosystem"
EVENT_PEER_REGISTERED = "faserf_ecosystem_peer_registered"


def _ensure_registry(hass: HomeAssistant) -> dict[str, dict[str, Any]]:
    """Return mutable peer map stored inside hass.data."""
    eco = hass.data.setdefault(ECOSYSTEM_KEY, {})
    peers = eco.setdefault("peers", {})
    if not isinstance(peers, dict):
        peers = {}
        eco["peers"] = peers
    return peers


def get_ecosystem_peers(
    hass: HomeAssistant, capability: str | None = None
) -> dict[str, dict[str, Any]]:
    """Return registered FaserF ecosystem peers, optionally filtered by capability."""
    peers = hass.data.get(ECOSYSTEM_KEY, {}).get("peers", {})
    if not isinstance(peers, dict):
        return {}
    if not capability:
        return dict(peers)
    return {
        domain: meta
        for domain, meta in peers.items()
        if isinstance(meta, dict) and capability in (meta.get("capabilities") or ())
    }


async def async_register_faserf_integration(
    hass: HomeAssistant,
    entry: ConfigEntry,
    *,
    capabilities: Iterable[str],
    counters_fn: Callable[[HomeAssistant, list[ConfigEntry]], dict[str, Any]]
    | None = None,
    peer_triggers: dict[str, dict[str, Any]] | None = None,
    enable_sentinel: bool = True,
) -> dict[str, Any]:
    """Register an integration on the shared FaserF ecosystem bus.

    - Stores capabilities & metadata in ``hass.data['faserf_ecosystem']['peers']``.
    - Optionally invokes native HA Sentinel registration (safe no-op if absent).
    - Emits ``faserf_ecosystem_peer_registered`` on the HA event bus.
    - Optionally initiates ``SOURCE_INTEGRATION_DISCOVERY`` for companion peers.
    """
    from homeassistant.config_entries import SOURCE_INTEGRATION_DISCOVERY
    from homeassistant.loader import async_get_integration

    domain = entry.domain
    caps = sorted({str(c).strip() for c in capabilities if str(c).strip()})

    version = "0.0.0"
    name = domain
    try:
        integration = await async_get_integration(hass, domain)
        manifest = integration.manifest
        version = str(manifest.get("version") or "0.0.0")
        name = str(manifest.get("name") or domain)
    except (ImportError, LookupError, OSError, RuntimeError, ValueError) as err:
        _LOGGER.debug("Could not read manifest for ecosystem peer %s: %s", domain, err)

    peer_meta: dict[str, Any] = {
        "domain": domain,
        "entry_id": entry.entry_id,
        "name": name,
        "version": version,
        "capabilities": caps,
    }
    _ensure_registry(hass)[domain] = peer_meta

    if enable_sentinel:
        try:
            await async_register_with_ha_sentinel(hass, entry, counters_fn=counters_fn)
        except (ImportError, LookupError, OSError, RuntimeError, ValueError) as err:
            _LOGGER.debug("HA Sentinel hook skipped for %s: %s", domain, err)

    try:
        hass.bus.async_fire(
            EVENT_PEER_REGISTERED,
            {"domain": domain, "capabilities": caps, "version": version},
        )
    except Exception as err:  # noqa: BLE001
        _LOGGER.debug("Ecosystem event fire skipped for %s: %s", domain, err)

    for target_domain, payload in (peer_triggers or {}).items():
        if target_domain == domain:
            continue
        try:
            await async_get_integration(hass, target_domain)
        except Exception as err:  # noqa: BLE001 — IntegrationNotFound is not a LookupError
            _LOGGER.debug("Optional peer %s not installed: %s", target_domain, err)
            continue
        try:
            if hass.config_entries.async_entries(target_domain):
                continue
            if hass.config_entries.flow.async_progress_by_handler(target_domain):
                continue
            await hass.config_entries.flow.async_init(
                target_domain,
                context={"source": SOURCE_INTEGRATION_DISCOVERY},
                data=dict(payload),
            )
        except (ImportError, LookupError, OSError, RuntimeError, ValueError) as err:
            _LOGGER.debug(
                "Ecosystem discovery trigger %s -> %s skipped: %s",
                domain,
                target_domain,
                err,
            )

    return peer_meta

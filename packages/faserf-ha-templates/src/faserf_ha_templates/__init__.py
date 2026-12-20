"""FaserF Home Assistant Integration Base Templates & Shared Runtime Helpers."""

from .ecosystem import (
    ECOSYSTEM_KEY,
    EVENT_PEER_REGISTERED,
    async_register_faserf_integration,
    get_ecosystem_peers,
)

__all__ = [
    "addon_client_base",
    "addon_discovery",
    "config_flow_base",
    "coordinator_base",
    "dashboard_bundle",
    "diagnostics_base",
    "ecosystem",
    "entity_base",
    "google_auth_base",
    "ha_sentinel_discovery",
    "llm_api_base",
    "opening_hours",
    "panel_api_base",
    "panel_base",
    "panel_loader",
    "repairs_base",
    "scraping_base",
    "standalone_pwa",
    "static_files",
    "update_base",
    "ws_api_base",
]

# Re-export primary ecosystem helpers for convenience
_ = (
    ECOSYSTEM_KEY,
    EVENT_PEER_REGISTERED,
    async_register_faserf_integration,
    get_ecosystem_peers,
)

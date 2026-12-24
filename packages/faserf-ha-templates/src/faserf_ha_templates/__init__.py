"""FaserF Home Assistant Integration Base Templates & Shared Runtime Helpers."""

from .ecosystem import (
    ECOSYSTEM_KEY,
    EVENT_PEER_REGISTERED,
    async_register_faserf_integration,
    get_ecosystem_peers,
)
from .notify_base import (
    CANONICAL_TOPIC_SLUGS,
    TRIAGE_TIERS,
    FaserfBotApi9NotifyEntity,
    build_bot_api9_notification_payload,
)

__all__ = [
    "a2a_router_base",
    "addon_client_base",
    "addon_discovery",
    "agent_supervisor_base",
    "config_flow_base",
    "config_flow_helpers",
    "config_flow_introspection",
    "coordinator_base",
    "dashboard_bundle",
    "demo_fixtures",
    "diagnostics_base",
    "ecosystem",
    "entity_base",
    "github_client_base",
    "github_client_cache",
    "google_auth_base",
    "ha_sentinel_discovery",
    "llm_api_base",
    "logging_base",
    "mcp_core",
    "mcp_server_base",
    "migration_base",
    "notify_base",
    "panel_api_base",
    "panel_base",
    "panel_loader",
    "portal_ast",
    "repairs_base",
    "scraping_base",
    "smart_task_router_base",
    "static_files",
    "update_base",
    "ws_api_base",
]

# Re-export primary ecosystem & notify helpers for convenience
_ = (
    CANONICAL_TOPIC_SLUGS,
    ECOSYSTEM_KEY,
    EVENT_PEER_REGISTERED,
    TRIAGE_TIERS,
    FaserfBotApi9NotifyEntity,
    async_register_faserf_integration,
    build_bot_api9_notification_payload,
    get_ecosystem_peers,
)

"""FaserF Home Assistant Integration Base Templates & Shared Runtime Helpers."""

from .automation_events import (
    HERMES_DOMAIN_EVENT_TYPE,
    VALID_EVENT_SEVERITIES,
    async_emit_hermes_domain_event,
    build_hermes_domain_event_data,
)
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
    build_companion_push_payload,
    build_launcher_ws_payload,
    extract_valid_action_ids,
)
from .retry_outbox import (
    RETRY_BACKOFF_SCHEDULE_S,
    PersistentRetryOutbox,
    RetryEntry,
)

__all__ = [
    "a2a_router_base",
    "addon_client_base",
    "addon_discovery",
    "agent_supervisor_base",
    "automation_events",
    "backup_base",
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
    "mcp_server_base",
    "migration_base",
    "notify_base",
    "panel_api_base",
    "panel_base",
    "panel_loader",
    "pii_migration",
    "portal_ast",
    "repairs_base",
    "retry_outbox",
    "scraping_base",
    "smart_task_router_base",
    "static_files",
    "update_base",
    "ws_api_base",
]

# Re-export primary ecosystem, event, retry & notify helpers for convenience
_ = (
    CANONICAL_TOPIC_SLUGS,
    ECOSYSTEM_KEY,
    EVENT_PEER_REGISTERED,
    HERMES_DOMAIN_EVENT_TYPE,
    RETRY_BACKOFF_SCHEDULE_S,
    TRIAGE_TIERS,
    VALID_EVENT_SEVERITIES,
    FaserfBotApi9NotifyEntity,
    PersistentRetryOutbox,
    RetryEntry,
    async_emit_hermes_domain_event,
    async_register_faserf_integration,
    build_bot_api9_notification_payload,
    build_companion_push_payload,
    build_hermes_domain_event_data,
    build_launcher_ws_payload,
    extract_valid_action_ids,
    get_ecosystem_peers,
)

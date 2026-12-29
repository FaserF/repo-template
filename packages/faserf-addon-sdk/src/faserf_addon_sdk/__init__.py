"""FaserF Home Assistant Add-on SDK."""

from faserf_update_core.mcp_core import (
    MCP_PROTOCOL_VERSION,
    McpServerConfig,
    McpServerCore,
    McpToolSpec,
    extract_token,
    redact_secrets,
    verify_token,
)

from .a2a_core import (
    A2A_PROTOCOL_VERSION,
    SUPPORTED_A2A_METHODS,
    A2ADispatcher,
    A2AHandler,
    build_agent_card,
)
from .account_sync import (
    LinkedAccountRecord,
    OidcAccountSyncState,
    OidcAccountSyncStore,
)
from .addon_auth import (
    INGRESS_ALLOWED_NETWORKS,
    INGRESS_ALLOWED_PEERS,
    AddonAuthConfig,
    AddonAuthManager,
)
from .addon_config import (
    configure_logging,
    get_supervisor_token,
    load_addon_options,
)
from .addon_oidc import (
    MultiProviderOidcClient,
    OidcProviderSpec,
    SupervisorOidcAutoConfigurator,
    resolve_request_origin,
    validate_authorize_url,
)
from .backup_hooks import (
    BACKUP_FORMAT_VERSION,
    compute_checksum,
    export_state,
    read_backup_file,
    restore_state,
    write_backup_file,
)
from .github_api import (
    async_addon_github_get,
    async_httpx_addon_github_get,
    make_addon_sentinel_proxy,
    resolve_addon_github_token,
    sync_addon_github_get,
)
from .ha_addon_discovery import (
    SupervisorDiscoveryClient,
    build_mcp_config,
    default_addon_hostname,
    discover_agy_headless_addon,
    discover_cevlon_scrum_addon,
)
from .hardware_probe import clear_hardware_metrics_cache, collect_hardware_metrics
from .health_routes import (
    SCHEMA_VERSION as HEALTH_SCHEMA_VERSION,
)
from .health_routes import (
    build_health_payload,
    make_aiohttp_health_routes,
)
from .heartbeat_mutex import HeartbeatMutex
from .issue_reporter_routes import (
    DEFAULT_GITHUB_OAUTH_CLIENT_ID,
    AddonIssueReporter,
    IssueReporterSettings,
    ReportEvent,
    create_issue_reporter_from_env,
    make_aiohttp_issue_reporter_routes,
    make_fastapi_issue_reporter_router,
)
from .logging_fastapi import (
    LogBroadcaster,
    RedactingAccessLogFilter,
    WebSocketLogHandler,
    create_fastapi_log_middleware,
    install_global_exception_hooks,
    log_anomaly,
    log_db_error,
    make_fastapi_log_router,
    redact_access_text,
)
from .logging_utils import (
    NOISY_THIRD_PARTY_LOGGERS,
    AddonLogConfig,
    HaLogFormatter,
    RingBufferHandler,
    SecretRedactingFilter,
    create_aiohttp_log_middleware,
    format_exception_detail,
    install_asyncio_exception_handler,
    load_addon_log_config,
    make_log_routes,
    setup_addon_logging,
    silence_noisy_loggers,
)
from .mcp_server import build_fastapi_mcp_router, ensure_mcp_token
from .mqtt_discovery import (
    MqttBrokerConfig,
    MutualServiceAnnouncement,
    build_ha_discovery_topic,
    build_ha_entity_payload,
    discover_supervisor_mqtt,
)
from .push_routes import (
    NtfyWakePublisher,
    build_ntfy_wake_payload,
    format_webpush_payload,
    make_aiohttp_push_routes,
)
from .release_cache import ETagReleaseCache
from .retry_queue import (
    ADDON_RETRY_BACKOFF_S,
    DiskBackedRetryQueue,
    QueuedServiceJob,
)
from .supervisor import SupervisorClient
from .telemetry_hooks import JsonlTelemetryEmitter
from .terminal_bridge import TerminalBridge, TerminalTarget
from .ws_bus import WebSocketBus
from .youtube_plugin_adapter import (
    VALID_YOUTUBE_BACKENDS,
    fetch_plugin_comments,
    fetch_plugin_ryd,
    fetch_plugin_search,
    fetch_plugin_sponsorblock,
    fetch_plugin_stream_info,
    resolve_youtube_backend,
)

try:
    from .fastapi_app import create_addon_app
    from .fastapi_middleware import (
        IngressPrefixMiddleware,
        extract_ingress_prefix,
        is_internal_ip,
        require_internal_or_token_auth,
    )
except ImportError:
    create_addon_app = None  # type: ignore[assignment]
    IngressPrefixMiddleware = None  # type: ignore[assignment,misc]
    extract_ingress_prefix = None  # type: ignore[assignment]
    is_internal_ip = None  # type: ignore[assignment]
    require_internal_or_token_auth = None  # type: ignore[assignment]

try:
    from .update_routes import register_update_routes
except ImportError as _update_exc:
    _update_err = _update_exc

    def register_update_routes(*_args: object, **_kwargs: object) -> None:
        raise ImportError(
            "register_update_routes requires the 'update' extra: "
            "pip install 'faserf-addon-sdk[update]'"
        ) from _update_err


__all__ = [
    "A2A_PROTOCOL_VERSION",
    "ADDON_RETRY_BACKOFF_S",
    "BACKUP_FORMAT_VERSION",
    "HEALTH_SCHEMA_VERSION",
    "INGRESS_ALLOWED_NETWORKS",
    "INGRESS_ALLOWED_PEERS",
    "MCP_PROTOCOL_VERSION",
    "NOISY_THIRD_PARTY_LOGGERS",
    "SUPPORTED_A2A_METHODS",
    "A2ADispatcher",
    "A2AHandler",
    "AddonAuthConfig",
    "AddonAuthManager",
    "AddonIssueReporter",
    "AddonLogConfig",
    "DEFAULT_GITHUB_OAUTH_CLIENT_ID",
    "IngressPrefixMiddleware",
    "IssueReporterSettings",
    "SupervisorClient",
    "VALID_YOUTUBE_BACKENDS",
    "WebSocketBus",
    "LogBroadcaster",
    "RedactingAccessLogFilter",
    "ReportEvent",
    "WebSocketLogHandler",
    "DiskBackedRetryQueue",
    "ETagReleaseCache",
    "HaLogFormatter",
    "HeartbeatMutex",
    "JsonlTelemetryEmitter",
    "LinkedAccountRecord",
    "McpServerConfig",
    "McpServerCore",
    "McpToolSpec",
    "MqttBrokerConfig",
    "MultiProviderOidcClient",
    "MutualServiceAnnouncement",
    "NtfyWakePublisher",
    "OidcAccountSyncState",
    "OidcAccountSyncStore",
    "OidcProviderSpec",
    "QueuedServiceJob",
    "RingBufferHandler",
    "SecretRedactingFilter",
    "SupervisorDiscoveryClient",
    "SupervisorOidcAutoConfigurator",
    "TerminalBridge",
    "TerminalTarget",
    "async_addon_github_get",
    "async_httpx_addon_github_get",
    "build_agent_card",
    "build_fastapi_mcp_router",
    "build_ha_discovery_topic",
    "build_ha_entity_payload",
    "build_health_payload",
    "build_mcp_config",
    "build_ntfy_wake_payload",
    "clear_hardware_metrics_cache",
    "collect_hardware_metrics",
    "compute_checksum",
    "configure_logging",
    "create_addon_app",
    "create_aiohttp_log_middleware",
    "create_fastapi_log_middleware",
    "create_issue_reporter_from_env",
    "default_addon_hostname",
    "discover_agy_headless_addon",
    "discover_cevlon_scrum_addon",
    "discover_supervisor_mqtt",
    "ensure_mcp_token",
    "export_state",
    "extract_ingress_prefix",
    "extract_token",
    "fetch_plugin_comments",
    "fetch_plugin_ryd",
    "fetch_plugin_search",
    "fetch_plugin_sponsorblock",
    "fetch_plugin_stream_info",
    "format_exception_detail",
    "format_webpush_payload",
    "get_supervisor_token",
    "install_asyncio_exception_handler",
    "install_global_exception_hooks",
    "is_internal_ip",
    "load_addon_log_config",
    "load_addon_options",
    "log_anomaly",
    "log_db_error",
    "make_addon_sentinel_proxy",
    "make_aiohttp_health_routes",
    "make_aiohttp_issue_reporter_routes",
    "make_aiohttp_push_routes",
    "make_fastapi_issue_reporter_router",
    "make_fastapi_log_router",
    "make_log_routes",
    "read_backup_file",
    "redact_access_text",
    "redact_secrets",
    "register_update_routes",
    "require_internal_or_token_auth",
    "resolve_addon_github_token",
    "resolve_request_origin",
    "resolve_youtube_backend",
    "restore_state",
    "setup_addon_logging",
    "silence_noisy_loggers",
    "sync_addon_github_get",
    "validate_authorize_url",
    "verify_token",
    "write_backup_file",
]

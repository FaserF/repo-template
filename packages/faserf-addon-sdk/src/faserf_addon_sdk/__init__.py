"""FaserF Home Assistant Add-on SDK."""

from .addon_auth import AddonAuthConfig, AddonAuthManager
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
    make_addon_sentinel_proxy,
    resolve_addon_github_token,
    sync_addon_github_get,
)
from .ha_addon_discovery import (
    SupervisorDiscoveryClient,
    build_mcp_config,
    default_addon_hostname,
)
from .health_routes import (
    SCHEMA_VERSION as HEALTH_SCHEMA_VERSION,
)
from .health_routes import (
    build_health_payload,
    make_aiohttp_health_routes,
)
from .heartbeat_mutex import HeartbeatMutex
from .logging_utils import (
    AddonLogConfig,
    HaLogFormatter,
    RingBufferHandler,
    SecretRedactingFilter,
    create_aiohttp_log_middleware,
    install_asyncio_exception_handler,
    load_addon_log_config,
    make_log_routes,
    setup_addon_logging,
)
from .release_cache import ETagReleaseCache
from .telemetry_hooks import JsonlTelemetryEmitter
from .terminal_bridge import TerminalBridge, TerminalTarget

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
    "BACKUP_FORMAT_VERSION",
    "HEALTH_SCHEMA_VERSION",
    "AddonAuthConfig",
    "AddonAuthManager",
    "AddonLogConfig",
    "ETagReleaseCache",
    "HaLogFormatter",
    "HeartbeatMutex",
    "JsonlTelemetryEmitter",
    "RingBufferHandler",
    "SecretRedactingFilter",
    "SupervisorDiscoveryClient",
    "TerminalBridge",
    "TerminalTarget",
    "async_addon_github_get",
    "build_health_payload",
    "build_mcp_config",
    "compute_checksum",
    "create_aiohttp_log_middleware",
    "default_addon_hostname",
    "export_state",
    "install_asyncio_exception_handler",
    "load_addon_log_config",
    "make_addon_sentinel_proxy",
    "make_aiohttp_health_routes",
    "make_log_routes",
    "read_backup_file",
    "register_update_routes",
    "resolve_addon_github_token",
    "restore_state",
    "setup_addon_logging",
    "sync_addon_github_get",
    "write_backup_file",
]

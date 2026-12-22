"""FaserF Home Assistant Add-on SDK."""

from .addon_auth import AddonAuthConfig, AddonAuthManager
from .ha_addon_discovery import (
    SupervisorDiscoveryClient,
    build_mcp_config,
    default_addon_hostname,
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
from .terminal_bridge import TerminalBridge, TerminalTarget

__all__ = [
    "AddonAuthConfig",
    "AddonAuthManager",
    "AddonLogConfig",
    "ETagReleaseCache",
    "HaLogFormatter",
    "HeartbeatMutex",
    "RingBufferHandler",
    "SecretRedactingFilter",
    "SupervisorDiscoveryClient",
    "TerminalBridge",
    "TerminalTarget",
    "build_mcp_config",
    "create_aiohttp_log_middleware",
    "default_addon_hostname",
    "install_asyncio_exception_handler",
    "load_addon_log_config",
    "make_log_routes",
    "setup_addon_logging",
]

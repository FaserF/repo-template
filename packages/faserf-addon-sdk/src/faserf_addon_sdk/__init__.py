"""FaserF Home Assistant Add-on SDK."""

from .addon_auth import AddonAuthConfig, AddonAuthManager
from .ha_addon_discovery import (
    SupervisorDiscoveryClient,
    build_mcp_config,
    default_addon_hostname,
)
from .heartbeat_mutex import HeartbeatMutex
from .release_cache import ETagReleaseCache
from .terminal_bridge import TerminalBridge, TerminalTarget

__all__ = [
    "AddonAuthConfig",
    "AddonAuthManager",
    "ETagReleaseCache",
    "HeartbeatMutex",
    "SupervisorDiscoveryClient",
    "TerminalBridge",
    "TerminalTarget",
    "build_mcp_config",
    "default_addon_hostname",
]

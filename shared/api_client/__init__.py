# SPDX-License-Identifier: MIT
"""Reusable, resource-saving, ban-safe HTTP & GitHub CLI client foundation."""

from .cache import CachedResponse, ConditionalHttpCache
from .client import DEFAULT_USER_AGENT, ApiClientError, ResilientApiClient
from .github import GhCliError, GhCommandResult, run_gh, run_gh_json
from .rate_limit import CircuitOpenError, RateLimitGuard, RateLimitSnapshot

__all__ = [
    "ApiClientError",
    "CachedResponse",
    "CircuitOpenError",
    "ConditionalHttpCache",
    "DEFAULT_USER_AGENT",
    "GhCliError",
    "GhCommandResult",
    "RateLimitGuard",
    "RateLimitSnapshot",
    "ResilientApiClient",
    "run_gh",
    "run_gh_json",
]

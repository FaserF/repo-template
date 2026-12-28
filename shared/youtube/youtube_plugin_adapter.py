# SPDX-License-Identifier: MIT
"""Re-export shim pointing to ``faserf_addon_sdk.youtube_plugin_adapter``."""

from __future__ import annotations

from faserf_addon_sdk.youtube_plugin_adapter import (
    VALID_YOUTUBE_BACKENDS,
    fetch_plugin_comments,
    fetch_plugin_ryd,
    fetch_plugin_search,
    fetch_plugin_sponsorblock,
    fetch_plugin_stream_info,
    resolve_youtube_backend,
)

__all__ = [
    "VALID_YOUTUBE_BACKENDS",
    "fetch_plugin_comments",
    "fetch_plugin_ryd",
    "fetch_plugin_search",
    "fetch_plugin_sponsorblock",
    "fetch_plugin_stream_info",
    "resolve_youtube_backend",
]

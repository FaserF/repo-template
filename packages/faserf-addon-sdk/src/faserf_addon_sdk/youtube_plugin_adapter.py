# SPDX-License-Identifier: MIT
"""Centralized SSoT adapter mapping Jellyfin YouTube plugin responses to Media Hub's canonical schema.

Supports opt-in ``youtube_backend="jellyfin_plugin"`` delegation to avoid duplicate
yt-dlp/Piped/SponsorBlock resources while keeping ``"builtin"`` as the default.
"""

from __future__ import annotations

import logging
from typing import Any
from urllib.parse import quote

import httpx

_LOGGER = logging.getLogger("faserf_addon_sdk.youtube_plugin_adapter")

VALID_YOUTUBE_BACKENDS = frozenset({"builtin", "jellyfin_plugin"})


def resolve_youtube_backend(options: dict[str, Any] | None, env_value: str = "") -> str:
    """Return ``'jellyfin_plugin'`` when explicitly opted in, otherwise ``'builtin'``."""
    raw = str((options or {}).get("youtube_backend") or env_value or "builtin").strip().lower()
    if raw in ("jellyfin", "jellyfin_plugin", "plugin"):
        return "jellyfin_plugin"
    return "builtin"


def _auth_headers(api_key: str) -> dict[str, str]:
    clean = api_key.strip()
    return {"X-Emby-Token": clean} if clean else {}


async def fetch_plugin_stream_info(
    base_url: str,
    api_key: str,
    video_id: str,
    *,
    audio_only: bool = False,
    max_height: int = 2160,
    timeout: float = 12.0,
) -> dict[str, Any] | None:
    """Fetch playable stream metadata from ``/api/youtubePlugin/stream/{videoId}/info``."""
    base = base_url.strip().rstrip("/")
    if not base or not video_id:
        return None
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.get(
                f"{base}/api/youtubePlugin/stream/{quote(video_id)}/info",
                headers=_auth_headers(api_key),
            )
            if resp.status_code != 200:
                return None
            data = resp.json() if resp.content else {}
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("youtube-jellyfin stream info unavailable for %s: %s", video_id, exc)
        return None
    if not isinstance(data, dict):
        return None

    hls_url = f"/api/v1/cinema/api/youtubePlugin/stream/{quote(video_id)}/master.m3u8"
    audio_url = f"/api/v1/cinema/api/youtubePlugin/stream/{quote(video_id)}/audio.m4a"
    raw_url = str(data.get("streamUrl") or data.get("url") or (audio_url if audio_only else hls_url)).strip()
    return {
        "video_id": video_id,
        "title": str(data.get("title") or data.get("Title") or video_id),
        "author": str(data.get("author") or data.get("channelTitle") or data.get("ChannelTitle") or ""),
        "channel_id": str(data.get("channelId") or data.get("ChannelId") or ""),
        "duration": int(data.get("durationSeconds") or data.get("duration") or 0),
        "thumbnail": str(
            data.get("thumbnailUrl") or data.get("thumbnail") or f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg"
        ),
        "stream_url": raw_url,
        "hls_url": hls_url,
        "audio_url": audio_url,
        "audio_only": audio_only,
        "max_height": max_height,
        "source": "jellyfin_plugin",
    }


async def fetch_plugin_search(
    base_url: str,
    api_key: str,
    query: str,
    *,
    limit: int = 20,
    timeout: float = 10.0,
) -> list[dict[str, Any]] | None:
    """Search YouTube via ``/api/youtubePlugin/search``."""
    base = base_url.strip().rstrip("/")
    q = query.strip()
    if not base or not q:
        return None
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.get(
                f"{base}/api/youtubePlugin/search",
                headers=_auth_headers(api_key),
                params={"q": q, "query": q, "limit": max(1, min(50, limit))},
            )
            if resp.status_code != 200:
                return None
            raw = resp.json() if resp.content else []
    except (httpx.HTTPError, ValueError) as exc:
        _LOGGER.debug("youtube-jellyfin search failed for %r: %s", q, exc)
        return None
    entries = raw if isinstance(raw, list) else (raw.get("items") or raw.get("results") or raw.get("videos") or [])
    out: list[dict[str, Any]] = []
    for item in entries:
        if not isinstance(item, dict):
            continue
        vid = str(item.get("videoId") or item.get("VideoId") or item.get("id") or "").strip()
        if not vid:
            continue
        out.append(
            {
                "video_id": vid,
                "id": vid,
                "title": str(item.get("title") or item.get("Title") or vid),
                "channel_name": str(item.get("channelTitle") or item.get("ChannelTitle") or item.get("author") or ""),
                "channel_id": str(item.get("channelId") or item.get("ChannelId") or ""),
                "duration": int(item.get("durationSeconds") or item.get("duration") or 0),
                "thumbnail": str(
                    item.get("thumbnailUrl") or item.get("thumbnail") or f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg"
                ),
                "source": "jellyfin_plugin",
            }
        )
    return out


async def fetch_plugin_sponsorblock(
    base_url: str,
    api_key: str,
    video_id: str,
    *,
    timeout: float = 6.0,
) -> list[dict[str, Any]] | None:
    """Fetch SponsorBlock segments via ``/api/youtubePlugin/sponsorblock/{videoId}``."""
    base = base_url.strip().rstrip("/")
    if not base or not video_id:
        return None
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.get(
                f"{base}/api/youtubePlugin/sponsorblock/{quote(video_id)}",
                headers=_auth_headers(api_key),
            )
            if resp.status_code != 200:
                return None
            raw = resp.json() if resp.content else []
    except (httpx.HTTPError, ValueError):
        return None
    return raw if isinstance(raw, list) else (raw.get("segments") or [])


async def fetch_plugin_ryd(
    base_url: str,
    api_key: str,
    video_id: str,
    *,
    timeout: float = 6.0,
) -> dict[str, Any] | None:
    """Fetch ReturnYouTubeDislike stats via ``/api/youtubePlugin/ryd/{videoId}``."""
    base = base_url.strip().rstrip("/")
    if not base or not video_id:
        return None
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.get(
                f"{base}/api/youtubePlugin/ryd/{quote(video_id)}",
                headers=_auth_headers(api_key),
            )
            if resp.status_code != 200:
                return None
            data = resp.json() if resp.content else {}
    except (httpx.HTTPError, ValueError):
        return None
    return data if isinstance(data, dict) else None


async def fetch_plugin_comments(
    base_url: str,
    api_key: str,
    video_id: str,
    *,
    timeout: float = 8.0,
) -> list[dict[str, Any]] | None:
    """Fetch top comments via ``/api/youtubePlugin/comments/{videoId}``."""
    base = base_url.strip().rstrip("/")
    if not base or not video_id:
        return None
    try:
        async with httpx.AsyncClient(timeout=timeout) as client:
            resp = await client.get(
                f"{base}/api/youtubePlugin/comments/{quote(video_id)}",
                headers=_auth_headers(api_key),
            )
            if resp.status_code != 200:
                return None
            raw = resp.json() if resp.content else []
    except (httpx.HTTPError, ValueError):
        return None
    return raw if isinstance(raw, list) else (raw.get("comments") or raw.get("items") or [])


__all__ = [
    "VALID_YOUTUBE_BACKENDS",
    "fetch_plugin_comments",
    "fetch_plugin_ryd",
    "fetch_plugin_search",
    "fetch_plugin_sponsorblock",
    "fetch_plugin_stream_info",
    "resolve_youtube_backend",
]

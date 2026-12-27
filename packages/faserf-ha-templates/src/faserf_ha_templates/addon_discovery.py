"""Universal Home Assistant add-on auto-discovery (Supervisor API + hostname probe)."""

from __future__ import annotations

import logging
import os
from dataclasses import dataclass
from typing import Any

import aiohttp

_LOGGER = logging.getLogger(__name__)


@dataclass(frozen=True, slots=True)
class DiscoveredAddon:
    """Metadata describing a discovered Home Assistant add-on instance."""

    slug: str
    name: str
    host: str
    port: int
    channel: str  # "local" | "edge" | "stable" | "probe"
    state: str = "started"
    version: str = ""
    source: str = "supervisor"

    @property
    def base_url(self) -> str:
        return f"http://{self.host}:{self.port}"


def classify_addon_channel(slug: str, slug_base: str) -> str | None:
    """Match an add-on slug against ``local``, ``edge``, or ``stable`` channels.

    Returns ``"local"``, ``"edge"``, ``"stable"``, or ``None`` if it does not match.
    """
    norm = slug.strip().lower()
    base = slug_base.strip().lower()
    if not norm or not base:
        return None
    if norm == f"local_{base}" or norm == f"local-{base}" or norm == base:
        return "local"
    if norm.endswith((f"_{base}-edge", f"_{base}_edge")) or norm == f"{base}-edge":
        return "edge"
    if norm.endswith((f"_{base}", f"-{base}")):
        return "stable"
    return None


async def _fetch_supervisor_addons(
    session: aiohttp.ClientSession,
    supervisor_url: str,
    token: str,
) -> list[dict[str, Any]]:
    headers = {"Authorization": f"Bearer {token}"}
    try:
        async with session.get(
            f"{supervisor_url.rstrip('/')}/addons",
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=5),
        ) as resp:
            if resp.status != 200:
                return []
            payload = await resp.json()
            addons = (
                (payload.get("data") or {}).get("addons")
                if isinstance(payload, dict)
                else []
            )
            return addons if isinstance(addons, list) else []
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        _LOGGER.debug("Supervisor /addons query failed: %s", exc)
        return []


async def _fetch_supervisor_addon_host(
    session: aiohttp.ClientSession,
    supervisor_url: str,
    token: str,
    slug: str,
) -> str:
    headers = {"Authorization": f"Bearer {token}"}
    try:
        async with session.get(
            f"{supervisor_url.rstrip('/')}/addons/{slug}/info",
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=5),
        ) as resp:
            if resp.status == 200:
                payload = await resp.json()
                data = payload.get("data") if isinstance(payload, dict) else None
                if isinstance(data, dict):
                    hostname = str(data.get("hostname") or "").strip()
                    if hostname:
                        return hostname
                    ip_addr = str(data.get("ip_address") or "").strip()
                    if ip_addr:
                        return ip_addr
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        _LOGGER.debug("Supervisor /addons/%s/info failed: %s", slug, exc)
    return slug.replace("_", "-")


async def _probe_http_health(
    session: aiohttp.ClientSession,
    host: str,
    port: int,
    health_path: str,
    timeout_seconds: float,
) -> bool:
    url = f"http://{host}:{port}{health_path}"
    try:
        async with session.get(
            url,
            timeout=aiohttp.ClientTimeout(total=timeout_seconds),
        ) as resp:
            return resp.status == 200
    except (aiohttp.ClientError, TimeoutError) as exc:
        _LOGGER.debug("Health probe failed for %s: %s", url, exc)
        return False


async def async_discover_ha_addon(
    session: aiohttp.ClientSession,
    slug_base: str,
    default_port: int,
    *,
    health_path: str = "/api/status",
    extra_hosts: list[str] | None = None,
    supervisor_url: str = "http://supervisor",
    supervisor_token: str | None = None,
    allow_supervisor_api: bool = False,
    probe_timeout: float = 2.0,
) -> DiscoveredAddon | None:
    """Discover a Home Assistant add-on across local, edge, and stable channels.

    By default probes candidate Docker/localhost hostnames without calling
    Supervisor's ``/addons`` HTTP endpoints using Core's ``SUPERVISOR_TOKEN``
    (deprecated in HA 2026.x, removed in HA 2027.6.0). Set
    ``allow_supervisor_api=True`` only when invoked with an add-on-scoped token.
    """
    token = (
        (
            supervisor_token
            if supervisor_token is not None
            else os.environ.get("SUPERVISOR_TOKEN", "")
        ).strip()
        if allow_supervisor_api
        else ""
    )

    if token:
        addons = await _fetch_supervisor_addons(session, supervisor_url, token)
        matches: list[tuple[int, str, dict[str, Any]]] = []
        channel_priority = {"local": 0, "edge": 1, "stable": 2}
        for addon in addons:
            if not isinstance(addon, dict):
                continue
            slug = str(addon.get("slug") or "").strip()
            channel = classify_addon_channel(slug, slug_base)
            if channel is None:
                continue
            state = str(addon.get("state") or "unknown").strip().lower()
            if state != "started":
                continue
            matches.append((channel_priority.get(channel, 9), channel, addon))

        matches.sort(key=lambda item: item[0])
        for _prio, channel, addon in matches:
            slug = str(addon["slug"]).strip()
            host = await _fetch_supervisor_addon_host(
                session, supervisor_url, token, slug
            )
            if await _probe_http_health(
                session, host, default_port, health_path, probe_timeout
            ):
                return DiscoveredAddon(
                    slug=slug,
                    name=str(addon.get("name") or slug),
                    host=host,
                    port=default_port,
                    channel=channel,
                    state=str(addon.get("state") or "started"),
                    version=str(addon.get("version") or ""),
                    source="supervisor",
                )

    candidates = [
        f"local-{slug_base}",
        slug_base,
        *(extra_hosts or []),
        "localhost",
        "127.0.0.1",
    ]
    seen: set[str] = set()
    for host in candidates:
        clean = host.strip()
        if not clean or clean in seen:
            continue
        seen.add(clean)
        if await _probe_http_health(
            session, clean, default_port, health_path, probe_timeout
        ):
            return DiscoveredAddon(
                slug=f"probe_{slug_base}",
                name=slug_base,
                host=clean,
                port=default_port,
                channel="probe",
                source="probe",
            )
    return None


@dataclass(frozen=True, slots=True)
class AddonLifecycleState:
    """Normalized lifecycle state of a paired Home Assistant add-on."""

    slug: str
    state: str  # "started" | "starting" | "stopped" | "error" | "missing" | "unknown"
    name: str = ""
    version: str = ""
    source: str = "supervisor"

    @property
    def is_running(self) -> bool:
        return self.state == "started"

    @property
    def is_stopped(self) -> bool:
        return self.state in {"stopped", "error", "missing"}


async def async_get_addon_lifecycle(
    session: aiohttp.ClientSession,
    slug: str,
    *,
    supervisor_url: str = "http://supervisor",
    supervisor_token: str | None = None,
    allow_supervisor_api: bool = False,
) -> AddonLifecycleState:
    """Query a paired add-on's lifecycle state without raising on stopped add-ons."""
    clean_slug = slug.strip()
    if not clean_slug:
        return AddonLifecycleState(slug="", state="unknown", source="none")

    token = (
        (
            supervisor_token
            if supervisor_token is not None
            else os.environ.get("SUPERVISOR_TOKEN", "")
        ).strip()
        if allow_supervisor_api
        else ""
    )
    if not token:
        return AddonLifecycleState(slug=clean_slug, state="unknown", source="disabled")

    headers = {"Authorization": f"Bearer {token}"}
    try:
        async with session.get(
            f"{supervisor_url.rstrip('/')}/addons/{clean_slug}/info",
            headers=headers,
            timeout=aiohttp.ClientTimeout(total=5),
        ) as resp:
            if resp.status == 404:
                return AddonLifecycleState(slug=clean_slug, state="missing")
            if resp.status != 200:
                return AddonLifecycleState(slug=clean_slug, state="unknown")
            payload = await resp.json()
            data = payload.get("data") if isinstance(payload, dict) else None
            if not isinstance(data, dict):
                return AddonLifecycleState(slug=clean_slug, state="unknown")
            raw_state = str(data.get("state") or "unknown").strip().lower()
            if raw_state not in {"started", "starting", "stopped", "error", "unknown"}:
                raw_state = "unknown"
            return AddonLifecycleState(
                slug=clean_slug,
                state=raw_state,
                name=str(data.get("name") or clean_slug),
                version=str(data.get("version") or ""),
                source="supervisor",
            )
    except (aiohttp.ClientError, TimeoutError, ValueError) as exc:
        _LOGGER.debug("Addon lifecycle check failed for %s: %s", clean_slug, exc)
        return AddonLifecycleState(slug=clean_slug, state="unknown")

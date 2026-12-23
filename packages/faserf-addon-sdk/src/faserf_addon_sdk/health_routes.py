"""Standardized /api/health and /api/ready routes for FaserF add-ons and services."""

from __future__ import annotations

import asyncio
import inspect
import time
from collections.abc import Awaitable, Callable, Mapping
from typing import Any

SCHEMA_VERSION = "1.0.0"

DependencyCheck = Callable[[], Awaitable[bool] | bool]


async def _run_check(check: DependencyCheck) -> tuple[bool, str | None]:
    try:
        res = check()
        if inspect.isawaitable(res):
            res = await res
        return bool(res), None
    except Exception as exc:  # noqa: BLE001 - health check must report failure status
        return False, f"{type(exc).__name__}: {exc}"


async def build_health_payload(
    *,
    service: str,
    version: str,
    started_at: float,
    checks: Mapping[str, DependencyCheck] | None = None,
    capabilities: list[str] | None = None,
    extra: Mapping[str, Any] | None = None,
) -> tuple[dict[str, Any], int]:
    """Compute a mutual-discovery-aligned health payload and HTTP status code."""
    deps: dict[str, dict[str, Any]] = {}
    all_ok = True
    if checks:
        names = list(checks.keys())
        results = await asyncio.gather(*(_run_check(checks[n]) for n in names))
        for name, (ok, err) in zip(names, results, strict=True):
            entry: dict[str, Any] = {"ok": ok}
            if err:
                entry["error"] = err
            deps[name] = entry
            if not ok:
                all_ok = False
    payload: dict[str, Any] = {
        "status": "ok" if all_ok else "degraded",
        "service": service,
        "version": version,
        "uptime_s": round(max(0.0, time.monotonic() - started_at), 2),
        "schema_version": SCHEMA_VERSION,
        "dependencies": deps,
    }
    if capabilities is not None:
        payload["capabilities"] = list(capabilities)
    if extra:
        payload.update(extra)
    return payload, (200 if all_ok else 503)


def make_aiohttp_health_routes(
    *,
    service: str,
    version: str = "0.0.0",
    started_at: float | None = None,
    dependency_checks: Mapping[str, DependencyCheck] | None = None,
    capabilities: list[str] | None = None,
    health_path: str = "/api/health",
    ready_path: str = "/api/ready",
) -> list[Any]:
    """Build aiohttp RouteDef handlers for /api/health (liveness) and /api/ready (readiness)."""
    from aiohttp import web

    t0 = started_at if started_at is not None else time.monotonic()

    async def _health_handler(_request: web.Request) -> web.Response:
        payload, _ = await build_health_payload(
            service=service,
            version=version,
            started_at=t0,
            checks=None,
            capabilities=capabilities,
        )
        return web.json_response(payload, status=200)

    async def _ready_handler(_request: web.Request) -> web.Response:
        payload, status = await build_health_payload(
            service=service,
            version=version,
            started_at=t0,
            checks=dependency_checks,
            capabilities=capabilities,
        )
        return web.json_response(payload, status=status)

    return [
        web.get(health_path, _health_handler),
        web.get(ready_path, _ready_handler),
    ]


__all__ = [
    "SCHEMA_VERSION",
    "DependencyCheck",
    "build_health_payload",
    "make_aiohttp_health_routes",
]

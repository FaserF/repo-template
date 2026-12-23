"""Standard aiohttp update REST + SSE routes for Home Assistant add-ons."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from collections.abc import Awaitable, Callable
from pathlib import Path
from typing import Any

from aiohttp import ClientSession, ClientTimeout, web
from faserf_update_core import (
    AiohttpTransport,
    Channel,
    CheckResult,
    UpdateCacheStore,
    UpdateChecker,
)

_LOGGER = logging.getLogger(__name__)
SUPERVISOR_URL = "http://supervisor"


def _load_settings(path: Path) -> dict[str, Any]:
    defaults: dict[str, Any] = {
        "channel": "stable",
        "auto_mode": "check_only",
        "skip_version": None,
    }
    if not path.is_file():
        return defaults
    try:
        raw = json.loads(path.read_text(encoding="utf-8"))
        if isinstance(raw, dict):
            defaults.update({k: v for k, v in raw.items() if k in defaults})
    except (OSError, ValueError) as exc:
        _LOGGER.debug("Failed reading update settings %s: %s", path, exc)
    return defaults


def _save_settings(path: Path, settings: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(settings, indent=2), encoding="utf-8")
    tmp.replace(path)


async def _supervisor_request(
    session: ClientSession,
    method: str,
    path: str,
) -> tuple[int, dict[str, Any]]:
    token = os.environ.get("SUPERVISOR_TOKEN", "")
    if not token:
        return 0, {}
    async with session.request(
        method,
        f"{SUPERVISOR_URL}{path}",
        headers={"Authorization": f"Bearer {token}"},
        timeout=ClientTimeout(total=30),
    ) as resp:
        try:
            payload = await resp.json()
        except ValueError:
            payload = {}
        return resp.status, payload if isinstance(payload, dict) else {}


def register_update_routes(
    app: web.Application,
    *,
    owner_repo: str,
    installed_version: str,
    data_dir: str | Path = "/data/.faserf_update",
    auth_check: Callable[[web.Request], Awaitable[bool]] | None = None,
    can_supervisor_update: bool = False,
) -> None:
    """Register /api/update/{status,check,install,settings,events} on an aiohttp app."""
    root = Path(data_dir)
    settings_path = root / "settings.json"
    cache = UpdateCacheStore(root / "update-cache.json")
    state: dict[str, Any] = {
        "phase": "idle",
        "pct": 0,
        "result": None,
        "settings": _load_settings(settings_path),
        "error": None,
    }
    subscribers: set[asyncio.Queue[dict[str, Any]]] = set()

    def _broadcast() -> None:
        snapshot = dict(state)
        for q in list(subscribers):
            try:
                q.put_nowait(snapshot)
            except asyncio.QueueFull:
                _LOGGER.debug("Dropping SSE update event for slow subscriber")

    async def _require_auth(request: web.Request) -> web.Response | None:
        if auth_check is not None and not await auth_check(request):
            return web.json_response({"error": "unauthorized"}, status=401)
        return None

    async def _do_check(*, force: bool = False) -> CheckResult:
        state["phase"] = "checking"
        state["error"] = None
        _broadcast()
        settings = state["settings"]
        channel: Channel = (
            settings["channel"]
            if settings.get("channel") in ("stable", "beta", "dev")
            else "stable"
        )
        async with ClientSession() as session:
            checker = UpdateChecker(
                AiohttpTransport(session),
                cache,
                app_name=owner_repo,
                app_version=installed_version,
            )
            result = await checker.check(
                owner_repo,
                installed_version=installed_version,
                channel=channel,
                force=force,
                skip_version=settings.get("skip_version"),
            )
        state["result"] = result.to_dict()
        state["phase"] = "available" if result.status == "available" else "idle"
        if result.status == "failed":
            state["error"] = result.reason
            state["phase"] = "failed"
        _broadcast()
        return result

    async def handle_status(request: web.Request) -> web.Response:
        if denied := await _require_auth(request):
            return denied
        return web.json_response(
            {
                **state,
                "installed_version": installed_version,
                "owner_repo": owner_repo,
                "install_supported": can_supervisor_update
                and bool(os.environ.get("SUPERVISOR_TOKEN")),
            }
        )

    async def handle_check(request: web.Request) -> web.Response:
        if denied := await _require_auth(request):
            return denied
        try:
            body = await request.json()
        except ValueError:
            body = {}
        result = await _do_check(force=bool(body.get("force", False)))
        return web.json_response(result.to_dict())

    async def handle_settings(request: web.Request) -> web.Response:
        if denied := await _require_auth(request):
            return denied
        body = await request.json()
        settings = dict(state["settings"])
        if body.get("channel") in ("stable", "beta", "dev"):
            settings["channel"] = body["channel"]
        if body.get("auto_mode") in ("check_only", "off", "supervisor"):
            settings["auto_mode"] = body["auto_mode"]
        if "skip_version" in body:
            settings["skip_version"] = body["skip_version"] or None
        state["settings"] = settings
        _save_settings(settings_path, settings)
        _broadcast()
        return web.json_response(settings)

    async def handle_install(request: web.Request) -> web.Response:
        if denied := await _require_auth(request):
            return denied
        if not can_supervisor_update or not os.environ.get("SUPERVISOR_TOKEN"):
            return web.json_response({"error": "notify_only"}, status=400)
        if state["phase"] == "installing":
            return web.json_response({"error": "already_running"}, status=409)

        state["phase"] = "installing"
        state["pct"] = 20
        _broadcast()
        async with ClientSession() as session:
            status, payload = await _supervisor_request(
                session, "POST", "/addons/self/update"
            )
        if status >= 400 or status == 0:
            state["phase"] = "failed"
            state["error"] = str(payload.get("message") or f"supervisor_http_{status}")
            _broadcast()
            return web.json_response({"error": state["error"]}, status=502)
        state["phase"] = "restart_required"
        state["pct"] = 100
        _broadcast()
        return web.json_response({"status": "updating"})

    async def handle_events(request: web.Request) -> web.StreamResponse:
        if denied := await _require_auth(request):
            return denied
        resp = web.StreamResponse(
            status=200,
            headers={
                "Content-Type": "text/event-stream",
                "Cache-Control": "no-cache",
                "Connection": "keep-alive",
            },
        )
        await resp.prepare(request)
        queue: asyncio.Queue[dict[str, Any]] = asyncio.Queue(maxsize=16)
        subscribers.add(queue)
        try:
            await resp.write(f"data: {json.dumps(state)}\n\n".encode())
            while not request.transport or not request.transport.is_closing():
                try:
                    item = await asyncio.wait_for(queue.get(), timeout=25.0)
                    await resp.write(f"data: {json.dumps(item)}\n\n".encode())
                except TimeoutError:
                    await resp.write(b": keepalive\n\n")
        except (ConnectionResetError, asyncio.CancelledError):
            _LOGGER.debug("Update SSE client disconnected")
        finally:
            subscribers.discard(queue)
        return resp

    app.router.add_get("/api/update/status", handle_status)
    app.router.add_post("/api/update/check", handle_check)
    app.router.add_post("/api/update/install", handle_install)
    app.router.add_post("/api/update/settings", handle_settings)
    app.router.add_get("/api/update/events", handle_events)

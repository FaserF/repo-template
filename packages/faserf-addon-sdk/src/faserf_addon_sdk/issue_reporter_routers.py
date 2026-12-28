"""FastAPI and aiohttp router factories for faserf_addon_sdk Issue Reporter."""

import asyncio
from collections.abc import Callable
from typing import Any

from .issue_reporter_routes import AddonIssueReporter, ReportEvent


def _make_auth_deps(auth_dep: Callable[..., Any] | None) -> list[Any]:
    from fastapi import Depends

    return [Depends(auth_dep)] if auth_dep is not None else []


def make_fastapi_issue_reporter_router(
    reporter: AddonIssueReporter,
    *,
    auth_dep: Callable[..., Any] | None = None,
    token_resolver: Callable[[Any], str | None] | None = None,
    on_device_linked: Callable[[Any, dict[str, Any], str], Any] | None = None,
    on_config_changed: Callable[[dict[str, Any]], Any] | None = None,
    prefix: str = "/api/issue-reporter",
) -> Any:
    from fastapi import APIRouter, Request

    deps = _make_auth_deps(auth_dep)
    router = APIRouter(prefix=prefix.rstrip("/"), tags=["issue-reporter"])

    def _tok(req: Request) -> str:
        resolved = token_resolver(req) if token_resolver is not None else None
        return (resolved or reporter.settings.token or "").strip()

    @router.get("/status", dependencies=deps)
    async def status(request: Request) -> dict[str, Any]:
        return {"ok": True, **reporter.status(linked_token=_tok(request))}

    @router.post("/config", dependencies=deps)
    async def update_config(request: Request) -> dict[str, Any]:
        body = await request.json()
        res = reporter.update_config(dict(body or {}))
        if on_config_changed is not None:
            on_config_changed(dict(body or {}))
        return {"ok": True, **res}

    @router.get("/open-issues", dependencies=deps)
    async def open_issues(request: Request, repo: str = "", limit: int = 30, force: bool = False, target: str = "") -> dict[str, Any]:
        return await asyncio.to_thread(reporter.list_open_issues, repo=repo, token=_tok(request), limit=limit, force=force, target=target)

    @router.post("/preview", dependencies=deps)
    async def preview(request: Request) -> dict[str, Any]:
        body = await request.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return {"ok": True, **reporter.build_draft(ev)}

    @router.post("/submit", dependencies=deps)
    async def submit(request: Request) -> dict[str, Any]:
        body = await request.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return await asyncio.to_thread(reporter.submit, ev, force_manual=bool(body.get("manual", True)), token_override=_tok(request), target_override=body.get("target"))

    @router.post("/relay", dependencies=deps)
    async def relay(request: Request) -> dict[str, Any]:
        body = await request.json()
        return await asyncio.to_thread(reporter.submit_raw, repo=str(body.get("repo") or reporter.settings.repo), title=str(body.get("title") or "Bug report"), body=str(body.get("body") or ""), labels=list(body.get("labels") or reporter.settings.labels), fingerprint=str(body.get("fingerprint") or ""), force_manual=True, token_override=_tok(request), target_override=body.get("target"), severity=str(body.get("severity") or "error"), environment=dict(body.get("environment") or {}))

    @router.post("/auth/device/start", dependencies=deps)
    async def device_start(request: Request) -> dict[str, Any]:
        body = await request.json() if (await request.body()) else {}
        return await asyncio.to_thread(reporter.start_device_flow, client_id=str(body.get("client_id") or ""), scope=str(body.get("scope") or "public_repo"))

    @router.post("/auth/device/poll", dependencies=deps)
    async def device_poll(request: Request) -> dict[str, Any]:
        body = await request.json()
        res = await asyncio.to_thread(reporter.poll_device_flow, str(body.get("device_code") or ""), client_id=str(body.get("client_id") or ""))
        if res.get("ok") and res.get("access_token") and on_device_linked is not None:
            on_device_linked(request, dict(res.get("user") or {}), str(res["access_token"]))
            res.pop("access_token", None)
        return res

    return router


def make_aiohttp_issue_reporter_routes(
    reporter: AddonIssueReporter,
    *,
    prefix: str = "/api/issue-reporter",
) -> list[tuple[str, str, Callable[..., Any]]]:
    from aiohttp import web

    clean = prefix.rstrip("/")

    async def _status(_req: web.Request) -> web.Response:
        return web.json_response({"ok": True, **reporter.status()})

    async def _config(req: web.Request) -> web.Response:
        body = await req.json()
        return web.json_response({"ok": True, **reporter.update_config(dict(body or {}))})

    async def _open(req: web.Request) -> web.Response:
        res = await asyncio.to_thread(reporter.list_open_issues, repo=req.query.get("repo", ""), limit=int(req.query.get("limit", "30")), force=req.query.get("force", "").lower() in ("1", "true"), target=req.query.get("target", ""))
        return web.json_response(res)

    async def _preview(req: web.Request) -> web.Response:
        body = await req.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return web.json_response({"ok": True, **reporter.build_draft(ev)})

    async def _submit(req: web.Request) -> web.Response:
        body = await req.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return web.json_response(await asyncio.to_thread(reporter.submit, ev, force_manual=bool(body.get("manual", True)), target_override=body.get("target")))

    async def _relay(req: web.Request) -> web.Response:
        body = await req.json()
        return web.json_response(await asyncio.to_thread(reporter.submit_raw, repo=str(body.get("repo") or reporter.settings.repo), title=str(body.get("title") or "Bug report"), body=str(body.get("body") or ""), labels=list(body.get("labels") or reporter.settings.labels), fingerprint=str(body.get("fingerprint") or ""), force_manual=True, target_override=body.get("target"), severity=str(body.get("severity") or "error")))

    async def _dev_start(_req: web.Request) -> web.Response:
        return web.json_response(await asyncio.to_thread(reporter.start_device_flow))

    async def _dev_poll(req: web.Request) -> web.Response:
        body = await req.json()
        res = await asyncio.to_thread(reporter.poll_device_flow, str(body.get("device_code") or ""))
        res.pop("access_token", None)
        return web.json_response(res)

    return [
        ("GET", f"{clean}/status", _status),
        ("POST", f"{clean}/config", _config),
        ("GET", f"{clean}/open-issues", _open),
        ("POST", f"{clean}/preview", _preview),
        ("POST", f"{clean}/submit", _submit),
        ("POST", f"{clean}/relay", _relay),
        ("POST", f"{clean}/auth/device/start", _dev_start),
        ("POST", f"{clean}/auth/device/poll", _dev_poll),
    ]

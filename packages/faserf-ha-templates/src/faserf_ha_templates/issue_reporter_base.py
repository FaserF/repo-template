"""Sentinel-grade GitHub Issue Reporter HTTP views for Home Assistant integrations."""

from __future__ import annotations

import asyncio
import hashlib
import json
import os
import re
import time
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable
from typing import Any

DEFAULT_GITHUB_OAUTH_CLIENT_ID = "Ov23liE95Rkax0xQLKIe"
_GITHUB_API = "https://api.github.com"
_API_VER = "2022-11-28"
_SECRET_RE = re.compile(
    r"((?:password|token|api[_-]?key|secret|authorization)\s*[:=]\s*['\"]?)([^\s'\",;}]+)",
    re.IGNORECASE,
)


def _redact(text: str) -> str:
    return _SECRET_RE.sub(r"\1[REDACTED]", text or "")


def _fetch_open_issues_sync(
    repo: str,
    token: str,
    limit: int,
    cache: dict[str, tuple[str, float, list[dict[str, Any]]]],
    force: bool = False,
) -> dict[str, Any]:
    clean = repo.strip()
    if not clean or "/" not in clean:
        return {"ok": False, "repo": clean, "issues": [], "cached": False, "error": "Invalid repo"}
    now = time.time()
    key = f"{clean}|{limit}"
    cached = cache.get(key)
    if not force and cached is not None and (now - cached[1]) < 300.0:
        return {"ok": True, "repo": clean, "issues": list(cached[2]), "cached": True, "error": None}
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": _API_VER,
        "User-Agent": "faserf-ha-issue-reporter/1.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if cached is not None and not force and cached[0]:
        headers["If-None-Match"] = cached[0]
    url = f"{_GITHUB_API}/repos/{clean}/issues?state=open&per_page={max(1, min(limit, 50))}"
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=12) as resp:
            raw = json.loads(resp.read().decode("utf-8"))
            issues = [
                {
                    "number": int(i.get("number") or 0),
                    "title": str(i.get("title") or ""),
                    "html_url": str(i.get("html_url") or ""),
                    "state": str(i.get("state") or "open"),
                    "labels": [str(lbl.get("name") or "") for lbl in (i.get("labels") or []) if isinstance(lbl, dict) and lbl.get("name")],
                    "comments": int(i.get("comments") or 0),
                }
                for i in (raw if isinstance(raw, list) else [])
                if isinstance(i, dict) and "pull_request" not in i
            ]
            cache[key] = (str(resp.headers.get("ETag") or ""), now, issues)
            return {"ok": True, "repo": clean, "issues": issues, "cached": False, "error": None}
    except urllib.error.HTTPError as exc:
        if exc.code == 304 and cached is not None:
            cache[key] = (cached[0], now, cached[2])
            return {"ok": True, "repo": clean, "issues": list(cached[2]), "cached": True, "error": None}
        return {"ok": cached is not None, "repo": clean, "issues": list(cached[2]) if cached else [], "cached": cached is not None, "error": _redact(f"HTTP {exc.code}: {exc.reason}")}
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return {"ok": cached is not None, "repo": clean, "issues": list(cached[2]) if cached else [], "cached": cached is not None, "error": _redact(str(exc))}


def register_issue_reporter_endpoints(
    hass: Any,
    domain: str,
    default_repo: str,
    *,
    app_version: str = "unknown",
    token_getter: Callable[[], str] | None = None,
    on_device_linked: Callable[[dict[str, Any], str], Any] | None = None,
) -> None:
    """Register /api/{domain}/issue-reporter/* HTTP views once per Home Assistant instance."""
    from homeassistant.components.http import HomeAssistantView

    marker = f"{domain}_issue_reporter_views_registered"
    if hass.data.get(marker):
        return
    hass.data[marker] = True

    cache: dict[str, tuple[str, float, list[dict[str, Any]]]] = {}

    def _get_token() -> str:
        if token_getter is not None:
            tok = (token_getter() or "").strip()
            if tok:
                return tok
        return os.getenv("GITHUB_TOKEN", "").strip()

    class _StatusView(HomeAssistantView):
        url = f"/api/{domain}/issue-reporter/status"
        name = f"api:{domain}:issue_reporter:status"
        requires_auth = True

        async def get(self, request: Any) -> Any:
            return self.json({
                "ok": True,
                "repo": default_repo,
                "app_version": app_version,
                "token_configured": bool(_get_token()),
                "oauth_client_id": os.getenv("GITHUB_OAUTH_CLIENT_ID", "").strip() or DEFAULT_GITHUB_OAUTH_CLIENT_ID,
            })

    class _OpenIssuesView(HomeAssistantView):
        url = f"/api/{domain}/issue-reporter/open-issues"
        name = f"api:{domain}:issue_reporter:open_issues"
        requires_auth = True

        async def get(self, request: Any) -> Any:
            limit = int(request.query.get("limit", "25"))
            force = request.query.get("force", "").lower() in ("1", "true")
            res = await asyncio.to_thread(_fetch_open_issues_sync, default_repo, _get_token(), limit, cache, force)
            return self.json(res)

    class _PreviewView(HomeAssistantView):
        url = f"/api/{domain}/issue-reporter/preview"
        name = f"api:{domain}:issue_reporter:preview"
        requires_auth = True

        async def post(self, request: Any) -> Any:
            body = await request.json()
            msg = _redact(str(body.get("message") or ""))
            err = _redact(str(body.get("error_type") or "Error"))
            fp = hashlib.sha256(f"{domain}|{err}|{msg}".encode()).hexdigest()[:16]
            title = f"[{domain}] {err}: {msg}"[:96]
            md = f"<!-- fingerprint: {fp} -->\n**Integration:** `{domain}` (`{app_version}`)\n\n```text\n{msg[:1500]}\n```"
            return self.json({"ok": True, "fingerprint": fp, "title": title, "body": md})

    class _SubmitView(HomeAssistantView):
        url = f"/api/{domain}/issue-reporter/submit"
        name = f"api:{domain}:issue_reporter:submit"
        requires_auth = True

        async def post(self, request: Any) -> Any:
            tok = _get_token()
            body = await request.json()
            title = _redact(str(body.get("title") or f"[{domain}] Issue report"))[:120]
            content = _redact(str(body.get("body") or body.get("message") or ""))[:5000]
            if not tok:
                return self.json({"ok": True, "status": "preview", "title": title, "body": content, "error": "Missing GitHub token"})
            payload = json.dumps({"title": title, "body": content, "labels": ["bug", "auto-reported"]}).encode("utf-8")
            headers = {
                "Accept": "application/vnd.github+json",
                "Authorization": f"Bearer {tok}",
                "X-GitHub-Api-Version": _API_VER,
                "Content-Type": "application/json",
                "User-Agent": f"faserf-ha-issue-reporter/{domain}",
            }

            def _post() -> dict[str, Any]:
                try:
                    req = urllib.request.Request(f"{_GITHUB_API}/repos/{default_repo}/issues", data=payload, headers=headers, method="POST")
                    with urllib.request.urlopen(req, timeout=12) as resp:
                        data = json.loads(resp.read().decode("utf-8"))
                    return {"ok": True, "status": "submitted", "issue_number": data.get("number"), "issue_url": data.get("html_url")}
                except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
                    return {"ok": False, "status": "error", "error": _redact(str(exc))}

            return self.json(await asyncio.to_thread(_post))

    class _DeviceStartView(HomeAssistantView):
        url = f"/api/{domain}/issue-reporter/auth/device/start"
        name = f"api:{domain}:issue_reporter:device_start"
        requires_auth = True

        async def post(self, request: Any) -> Any:
            cid = os.getenv("GITHUB_OAUTH_CLIENT_ID", "").strip() or DEFAULT_GITHUB_OAUTH_CLIENT_ID
            form = urllib.parse.urlencode({"client_id": cid, "scope": "public_repo"}).encode("utf-8")

            def _start() -> dict[str, Any]:
                try:
                    req = urllib.request.Request("https://github.com/login/device/code", data=form, headers={"Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"}, method="POST")
                    with urllib.request.urlopen(req, timeout=12) as resp:
                        data = json.loads(resp.read().decode("utf-8"))
                    return {"ok": True, **data}
                except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
                    return {"ok": False, "error": _redact(str(exc))}

            return self.json(await asyncio.to_thread(_start))

    class _DevicePollView(HomeAssistantView):
        url = f"/api/{domain}/issue-reporter/auth/device/poll"
        name = f"api:{domain}:issue_reporter:device_poll"
        requires_auth = True

        async def post(self, request: Any) -> Any:
            body = await request.json()
            cid = os.getenv("GITHUB_OAUTH_CLIENT_ID", "").strip() or DEFAULT_GITHUB_OAUTH_CLIENT_ID
            form = urllib.parse.urlencode({"client_id": cid, "device_code": str(body.get("device_code") or ""), "grant_type": "urn:ietf:params:oauth:grant-type:device_code"}).encode("utf-8")

            def _poll() -> dict[str, Any]:
                try:
                    req = urllib.request.Request("https://github.com/login/oauth/access_token", data=form, headers={"Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"}, method="POST")
                    with urllib.request.urlopen(req, timeout=12) as resp:
                        data = json.loads(resp.read().decode("utf-8"))
                    tok = str(data.get("access_token") or "").strip()
                    if not tok:
                        return {"ok": False, "status": str(data.get("error") or "pending")}
                    if on_device_linked is not None:
                        on_device_linked({}, tok)
                    return {"ok": True, "status": "authorized"}
                except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
                    return {"ok": False, "status": "error", "error": _redact(str(exc))}

            return self.json(await asyncio.to_thread(_poll))

    for view_cls in (_StatusView, _OpenIssuesView, _PreviewView, _SubmitView, _DeviceStartView, _DevicePollView):
        hass.http.register_view(view_cls())

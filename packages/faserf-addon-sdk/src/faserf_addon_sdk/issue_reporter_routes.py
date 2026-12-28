"""Sentinel-grade GitHub Issue Reporter routes (FastAPI & aiohttp) for faserf-addon-sdk."""

from __future__ import annotations

import hashlib
import json
import os
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

from .logging_utils import SecretRedactingFilter

DEFAULT_GITHUB_OAUTH_CLIENT_ID = "Ov23liE95Rkax0xQLKIe"
_DEVICE_CODE_URL = "https://github.com/login/device/code"
_DEVICE_TOKEN_URL = "https://github.com/login/oauth/access_token"
_GITHUB_API = "https://api.github.com"
_API_VER = "2022-11-28"

_LEAK_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("private_key", re.compile(r"-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----")),
    ("github_token", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9_]{20,255}\b|\bgithub_pat_[A-Za-z0-9_]{20,255}\b")),
    ("jwt", re.compile(r"\beyJ[A-Za-z0-9_-]{8,}\.eyJ[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\b")),
    ("api_token", re.compile(r"\b(?:sk-[A-Za-z0-9_-]{20,}|xox[baprs]-[A-Za-z0-9-]{10,}|AKIA[0-9A-Z]{16})\b")),
    ("private_domain", re.compile(r"\b[a-zA-Z0-9.-]+\.(?:tailnet\.[a-zA-Z0-9.-]+|ts\.net|local|lan|home\.arpa|internal|fritz\.box)\b", re.IGNORECASE)),
    ("tailscale_ip", re.compile(r"\b100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3}\b")),
    ("email", re.compile(r"\b[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}\b")),
)


@dataclass(slots=True)
class IssueReporterSettings:
    enabled: bool = False
    repo: str = ""
    token: str = ""
    app_name: str = "app"
    app_version: str = "unknown"
    max_per_hour: int = 5
    dedup_window_seconds: float = 3600.0
    labels: tuple[str, ...] = ("bug", "auto-reported")
    oauth_client_id: str = DEFAULT_GITHUB_OAUTH_CLIENT_ID


@dataclass(slots=True)
class ReportEvent:
    category: str
    error_type: str
    message: str
    stack_trace: str = ""
    context: dict[str, Any] = field(default_factory=dict)


def _http_err_detail(exc: urllib.error.HTTPError) -> str:
    try:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        parsed = json.loads(raw) if raw.strip() else {}
        if isinstance(parsed, dict) and parsed.get("message"):
            return f"HTTP {exc.code}: {parsed['message']}"
    except (OSError, json.JSONDecodeError):
        raw = ""
    return f"HTTP {exc.code}: {exc.reason}"


def _verify_no_leaks(title: str, body: str) -> tuple[bool, list[str]]:
    blob = f"{title}\n{body}"
    reasons = [name for name, pat in _LEAK_PATTERNS if pat.search(blob)]
    return (len(reasons) == 0), reasons


def _load_shared_reporter_cls() -> Any | None:
    candidate = Path(__file__).resolve().parents[3] / "shared" / "issue-reporter"
    if (candidate / "reporter.py").is_file():
        import importlib.util

        spec = importlib.util.spec_from_file_location("_faserf_shared_reporter", candidate / "reporter.py")
        if spec and spec.loader:
            mod = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(mod)
            return mod
    return None


class AddonIssueReporter:
    """Self-contained Sentinel-grade issue reporter usable from wheels & git subdirs."""

    def __init__(self, settings: IssueReporterSettings) -> None:
        self.settings = settings
        self._redactor = SecretRedactingFilter()
        self._lock = threading.Lock()
        self._seen: dict[str, float] = {}
        self._sent: list[float] = []
        self._issues_cache: dict[str, tuple[str, float, list[dict[str, Any]]]] = {}
        self._rate_limit_until = 0.0
        self._coalesced: dict[str, tuple[ReportEvent, int, float]] = {}

    def status(self, *, linked_token: str | None = None) -> dict[str, Any]:
        tok = (linked_token or self.settings.token or "").strip()
        return {
            "enabled": self.settings.enabled,
            "repo": self.settings.repo,
            "token_configured": bool(tok),
            "app_name": self.settings.app_name,
            "app_version": self.settings.app_version,
            "max_per_hour": self.settings.max_per_hour,
            "oauth_client_id": self.settings.oauth_client_id or DEFAULT_GITHUB_OAUTH_CLIENT_ID,
        }

    def redact(self, text: str) -> str:
        return self._redactor.redact(text or "")

    def fingerprint(self, event: ReportEvent) -> str:
        clean = self.redact(f"{event.category}|{event.error_type}|{event.message}")
        return hashlib.sha256(clean.encode("utf-8")).hexdigest()[:16]

    def build_draft(self, event: ReportEvent) -> dict[str, Any]:
        fp = self.fingerprint(event)
        msg = self.redact(event.message).replace("\n", " ").strip()
        title = f"[{event.category}] {event.error_type}: {msg}"[:96]
        lines = [
            f"<!-- fingerprint: {fp} -->",
            f"**App:** `{self.settings.app_name}` (`{self.settings.app_version}`)",
            f"**Category:** `{event.category}` | **Error:** `{event.error_type}`",
            "",
            "### Message",
            "```text",
            self.redact(event.message)[:1500],
            "```",
        ]
        if event.stack_trace:
            lines.extend(["", "### Stack Trace", "```text", self.redact(event.stack_trace)[:4000], "```"])
        if event.context:
            lines.extend(["", "### Context", "```json", self.redact(json.dumps(event.context, default=str))[:1200], "```"])
        body = "\n".join(lines)
        safe, leaks = _verify_no_leaks(title, body)
        return {"fingerprint": fp, "title": title, "body": body, "leak_clean": safe, "leaks": leaks}

    def record_event(
        self,
        *,
        category: str,
        error_type: str,
        message: str,
        stack_trace: str = "",
        context: dict[str, Any] | None = None,
    ) -> None:
        if not self.settings.enabled:
            return
        ev = ReportEvent(category=category, error_type=error_type, message=message, stack_trace=stack_trace, context=dict(context or {}))
        fp = self.fingerprint(ev)
        now = time.monotonic()
        with self._lock:
            prev = self._coalesced.get(fp)
            if prev is None:
                self._coalesced[fp] = (ev, 1, now)
            else:
                self._coalesced[fp] = (prev[0], prev[1] + 1, prev[2])

    def flush_coalesced(self, *, window_seconds: float = 30.0, token_override: str | None = None) -> list[dict[str, Any]]:
        now = time.monotonic()
        ready: list[tuple[ReportEvent, int]] = []
        with self._lock:
            keep: dict[str, tuple[ReportEvent, int, float]] = {}
            for fp, (ev, count, first_ts) in self._coalesced.items():
                if now - first_ts >= window_seconds:
                    ready.append((ev, count))
                else:
                    keep[fp] = (ev, count, first_ts)
            self._coalesced = keep
        out: list[dict[str, Any]] = []
        for ev, count in ready:
            if count > 1:
                ev.context["coalesced_count"] = count
            out.append(self.submit(ev, token_override=token_override))
        return out

    def list_open_issues(self, *, repo: str = "", token: str = "", limit: int = 30, force: bool = False) -> dict[str, Any]:
        target = (repo or self.settings.repo).strip()
        if not target or "/" not in target:
            return {"ok": False, "repo": target, "issues": [], "cached": False, "error": "Invalid repo"}
        safe_limit = max(1, min(int(limit), 100))
        key = f"{target}|{safe_limit}"
        now = time.time()
        with self._lock:
            cached = self._issues_cache.get(key)
            if not force and cached is not None and (now - cached[1]) < 300.0:
                return {"ok": True, "repo": target, "issues": list(cached[2]), "cached": True, "error": None}
            if now < self._rate_limit_until:
                return {
                    "ok": cached is not None,
                    "repo": target,
                    "issues": list(cached[2]) if cached else [],
                    "cached": cached is not None,
                    "error": "GitHub rate limit active",
                }
            etag = cached[0] if cached else ""
        url = f"{_GITHUB_API}/repos/{target}/issues?state=open&per_page={safe_limit}&sort=updated&direction=desc"
        headers = {"Accept": "application/vnd.github+json", "X-GitHub-Api-Version": _API_VER, "User-Agent": f"faserf-issue-reporter/{self.settings.app_name}"}
        tok = (token or self.settings.token).strip()
        if tok:
            headers["Authorization"] = f"Bearer {tok}"
        if etag and not force:
            headers["If-None-Match"] = etag
        try:
            req = urllib.request.Request(url, headers=headers, method="GET")
            with urllib.request.urlopen(req, timeout=12) as resp:
                raw = json.loads(resp.read().decode("utf-8"))
                issues = [
                    {
                        "number": int(i.get("number") or 0),
                        "title": str(i.get("title") or ""),
                        "html_url": str(i.get("html_url") or ""),
                        "state": str(i.get("state") or "open"),
                        "labels": [str(lbl.get("name") or "") for lbl in (i.get("labels") or []) if isinstance(lbl, dict) and lbl.get("name")],
                        "updated_at": str(i.get("updated_at") or ""),
                        "comments": int(i.get("comments") or 0),
                    }
                    for i in (raw if isinstance(raw, list) else [])
                    if isinstance(i, dict) and "pull_request" not in i
                ]
                new_etag = str(resp.headers.get("ETag") or etag)
                with self._lock:
                    self._issues_cache[key] = (new_etag, now, issues)
                return {"ok": True, "repo": target, "issues": issues, "cached": False, "error": None}
        except urllib.error.HTTPError as exc:
            if exc.code == 304 and cached is not None:
                with self._lock:
                    self._issues_cache[key] = (cached[0], now, cached[2])
                return {"ok": True, "repo": target, "issues": list(cached[2]), "cached": True, "error": None}
            if exc.code in (403, 429):
                with self._lock:
                    self._rate_limit_until = max(self._rate_limit_until, now + 300.0)
            detail = self.redact(_http_err_detail(exc))
            return {"ok": cached is not None, "repo": target, "issues": list(cached[2]) if cached else [], "cached": cached is not None, "error": detail}
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            detail = self.redact(str(exc))
            return {"ok": cached is not None, "repo": target, "issues": list(cached[2]) if cached else [], "cached": cached is not None, "error": detail}

    def _find_duplicate(self, repo: str, token: str, fp: str) -> int | None:
        q = urllib.parse.quote(f'repo:{repo} is:issue is:open "fingerprint: {fp}"')
        url = f"{_GITHUB_API}/search/issues?q={q}&per_page=1"
        headers = {"Accept": "application/vnd.github+json", "Authorization": f"Bearer {token}", "X-GitHub-Api-Version": _API_VER, "User-Agent": f"faserf-issue-reporter/{self.settings.app_name}"}
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=10) as resp:
                items = json.loads(resp.read().decode("utf-8")).get("items") or []
            return int(items[0]["number"]) if items and items[0].get("number") else None
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError):
            return None

    def submit_raw(
        self,
        *,
        repo: str,
        title: str,
        body: str,
        labels: list[str] | None = None,
        fingerprint: str = "",
        force_manual: bool = False,
        token_override: str | None = None,
    ) -> dict[str, Any]:
        if not self.settings.enabled and not force_manual:
            return {"ok": False, "status": "disabled", "error": "Auto-reporting is disabled"}
        clean_title = self.redact(title)[:120]
        clean_body = self.redact(body)[:6000]
        safe, leaks = _verify_no_leaks(clean_title, clean_body)
        if not safe:
            return {"ok": False, "status": "error", "error": f"leak_guard_blocked:{','.join(leaks)}"}
        target = (repo or self.settings.repo).strip()
        tok = (token_override or self.settings.token).strip()
        if not target or not tok:
            return {"ok": True, "status": "preview", "title": clean_title, "body": clean_body, "fingerprint": fingerprint, "error": "Missing repo or GitHub token"}
        now = time.monotonic()
        with self._lock:
            self._seen = {k: v for k, v in self._seen.items() if now - v < self.settings.dedup_window_seconds}
            if fingerprint and fingerprint in self._seen and not force_manual:
                return {"ok": True, "status": "deduplicated", "fingerprint": fingerprint}
            self._sent = [t for t in self._sent if now - t < 3600.0]
            if len(self._sent) >= self.settings.max_per_hour and not force_manual:
                return {"ok": False, "status": "rate_limited", "error": "Hourly limit reached"}
            if fingerprint:
                self._seen[fingerprint] = now
            self._sent.append(now)
        headers = {"Accept": "application/vnd.github+json", "Authorization": f"Bearer {tok}", "X-GitHub-Api-Version": _API_VER, "Content-Type": "application/json", "User-Agent": f"faserf-issue-reporter/{self.settings.app_name}"}
        dup_num = self._find_duplicate(target, tok, fingerprint) if fingerprint else None
        try:
            if dup_num is not None:
                url = f"{_GITHUB_API}/repos/{target}/issues/{dup_num}/comments"
                payload = json.dumps({"body": clean_body}).encode("utf-8")
                with urllib.request.urlopen(urllib.request.Request(url, data=payload, headers=headers, method="POST"), timeout=12) as resp:
                    data = json.loads(resp.read().decode("utf-8"))
                return {"ok": True, "status": "submitted", "commented": True, "issue_number": dup_num, "issue_url": str(data.get("html_url") or ""), "fingerprint": fingerprint}
            url = f"{_GITHUB_API}/repos/{target}/issues"
            payload = json.dumps({"title": clean_title, "body": clean_body, "labels": list(labels or self.settings.labels)}).encode("utf-8")
            with urllib.request.urlopen(urllib.request.Request(url, data=payload, headers=headers, method="POST"), timeout=12) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            return {"ok": True, "status": "submitted", "commented": False, "issue_number": int(data.get("number") or 0), "issue_url": str(data.get("html_url") or ""), "fingerprint": fingerprint}
        except urllib.error.HTTPError as exc:
            return {"ok": False, "status": "error", "error": self.redact(_http_err_detail(exc))}
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            return {"ok": False, "status": "error", "error": self.redact(str(exc))}

    def submit(self, event: ReportEvent, *, force_manual: bool = False, token_override: str | None = None) -> dict[str, Any]:
        draft = self.build_draft(event)
        return self.submit_raw(
            repo=self.settings.repo,
            title=draft["title"],
            body=draft["body"],
            fingerprint=draft["fingerprint"],
            force_manual=force_manual,
            token_override=token_override,
        )

    def start_device_flow(self, *, client_id: str = "", scope: str = "public_repo") -> dict[str, Any]:
        cid = (client_id or self.settings.oauth_client_id or os.getenv("GITHUB_OAUTH_CLIENT_ID") or DEFAULT_GITHUB_OAUTH_CLIENT_ID).strip()
        form = urllib.parse.urlencode({"client_id": cid, "scope": scope}).encode("utf-8")
        req = urllib.request.Request(_DEVICE_CODE_URL, data=form, headers={"Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=12) as resp:
                data = json.loads(resp.read().decode("utf-8"))
            return {"ok": True, "client_id": cid, "device_code": str(data.get("device_code") or ""), "user_code": str(data.get("user_code") or ""), "verification_uri": str(data.get("verification_uri") or "https://github.com/login/device"), "expires_in": int(data.get("expires_in") or 900), "interval": int(data.get("interval") or 5)}
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            return {"ok": False, "error": self.redact(str(exc))}

    def poll_device_flow(self, device_code: str, *, client_id: str = "") -> dict[str, Any]:
        cid = (client_id or self.settings.oauth_client_id or os.getenv("GITHUB_OAUTH_CLIENT_ID") or DEFAULT_GITHUB_OAUTH_CLIENT_ID).strip()
        form = urllib.parse.urlencode({"client_id": cid, "device_code": device_code.strip(), "grant_type": "urn:ietf:params:oauth:grant-type:device_code"}).encode("utf-8")
        req = urllib.request.Request(_DEVICE_TOKEN_URL, data=form, headers={"Accept": "application/json", "Content-Type": "application/x-www-form-urlencoded"}, method="POST")
        try:
            with urllib.request.urlopen(req, timeout=12) as resp:
                data = json.loads(resp.read().decode("utf-8"))
        except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            return {"ok": False, "status": "error", "error": self.redact(str(exc))}
        token = str(data.get("access_token") or "").strip()
        if not token:
            return {"ok": False, "status": str(data.get("error") or "pending"), "error": str(data.get("error_description") or data.get("error") or ""), "interval": data.get("interval")}
        user: dict[str, Any] = {}
        try:
            ureq = urllib.request.Request(f"{_GITHUB_API}/user", headers={"Accept": "application/vnd.github+json", "Authorization": f"Bearer {token}", "X-GitHub-Api-Version": _API_VER, "User-Agent": f"faserf-issue-reporter/{self.settings.app_name}"})
            with urllib.request.urlopen(ureq, timeout=10) as uresp:
                ud = json.loads(uresp.read().decode("utf-8"))
                user = {"login": str(ud.get("login") or ""), "name": str(ud.get("name") or ud.get("login") or ""), "avatar_url": str(ud.get("avatar_url") or "")}
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError):
            user = {}
        return {"ok": True, "status": "authorized", "access_token": token, "user": user}


def create_issue_reporter_from_env(default_repo: str = "", app_name: str = "app", app_version: str = "unknown") -> AddonIssueReporter:
    enabled = os.getenv("ISSUE_REPORTER_ENABLED", "").strip().lower() in ("1", "true", "yes", "on")
    repo = os.getenv("ISSUE_REPORTER_REPO", "").strip() or default_repo
    token = os.getenv("GITHUB_TOKEN", "").strip()
    cid = os.getenv("GITHUB_OAUTH_CLIENT_ID", "").strip() or DEFAULT_GITHUB_OAUTH_CLIENT_ID
    return AddonIssueReporter(IssueReporterSettings(enabled=enabled, repo=repo, token=token, app_name=app_name, app_version=app_version, oauth_client_id=cid))


def make_fastapi_issue_reporter_router(
    reporter: AddonIssueReporter,
    *,
    auth_dep: Callable[..., Any] | None = None,
    token_resolver: Callable[[Any], str | None] | None = None,
    on_device_linked: Callable[[Any, dict[str, Any], str], Any] | None = None,
    prefix: str = "/api/issue-reporter",
) -> Any:
    import asyncio

    from fastapi import APIRouter, Depends, Request

    deps = [Depends(auth_dep)] if auth_dep is not None else []
    router = APIRouter(prefix=prefix.rstrip("/"), tags=["issue-reporter"])

    def _tok(req: Request) -> str:
        resolved = token_resolver(req) if token_resolver is not None else None
        return (resolved or reporter.settings.token or "").strip()

    @router.get("/status", dependencies=deps)
    async def status(request: Request) -> dict[str, Any]:
        return {"ok": True, **reporter.status(linked_token=_tok(request))}

    @router.get("/open-issues", dependencies=deps)
    async def open_issues(request: Request, repo: str = "", limit: int = 30, force: bool = False) -> dict[str, Any]:
        return await asyncio.to_thread(reporter.list_open_issues, repo=repo, token=_tok(request), limit=limit, force=force)

    @router.post("/preview", dependencies=deps)
    async def preview(request: Request) -> dict[str, Any]:
        body = await request.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return {"ok": True, **reporter.build_draft(ev)}

    @router.post("/submit", dependencies=deps)
    async def submit(request: Request) -> dict[str, Any]:
        body = await request.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return await asyncio.to_thread(reporter.submit, ev, force_manual=bool(body.get("manual", True)), token_override=_tok(request))

    @router.post("/relay", dependencies=deps)
    async def relay(request: Request) -> dict[str, Any]:
        body = await request.json()
        return await asyncio.to_thread(reporter.submit_raw, repo=str(body.get("repo") or reporter.settings.repo), title=str(body.get("title") or "Bug report"), body=str(body.get("body") or ""), labels=list(body.get("labels") or reporter.settings.labels), fingerprint=str(body.get("fingerprint") or ""), force_manual=True, token_override=_tok(request))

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
    import asyncio

    from aiohttp import web

    clean = prefix.rstrip("/")

    async def _status(_req: web.Request) -> web.Response:
        return web.json_response({"ok": True, **reporter.status()})

    async def _open(req: web.Request) -> web.Response:
        res = await asyncio.to_thread(reporter.list_open_issues, repo=req.query.get("repo", ""), limit=int(req.query.get("limit", "30")), force=req.query.get("force", "").lower() in ("1", "true"))
        return web.json_response(res)

    async def _preview(req: web.Request) -> web.Response:
        body = await req.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return web.json_response({"ok": True, **reporter.build_draft(ev)})

    async def _submit(req: web.Request) -> web.Response:
        body = await req.json()
        ev = ReportEvent(category=str(body.get("category") or "backend"), error_type=str(body.get("error_type") or "Error"), message=str(body.get("message") or ""), stack_trace=str(body.get("stack_trace") or ""), context=dict(body.get("context") or {}))
        return web.json_response(await asyncio.to_thread(reporter.submit, ev, force_manual=bool(body.get("manual", True))))

    async def _relay(req: web.Request) -> web.Response:
        body = await req.json()
        return web.json_response(await asyncio.to_thread(reporter.submit_raw, repo=str(body.get("repo") or reporter.settings.repo), title=str(body.get("title") or "Bug report"), body=str(body.get("body") or ""), labels=list(body.get("labels") or reporter.settings.labels), fingerprint=str(body.get("fingerprint") or ""), force_manual=True))

    async def _dev_start(_req: web.Request) -> web.Response:
        return web.json_response(await asyncio.to_thread(reporter.start_device_flow))

    async def _dev_poll(req: web.Request) -> web.Response:
        body = await req.json()
        res = await asyncio.to_thread(reporter.poll_device_flow, str(body.get("device_code") or ""))
        res.pop("access_token", None)
        return web.json_response(res)

    return [
        ("GET", f"{clean}/status", _status),
        ("GET", f"{clean}/open-issues", _open),
        ("POST", f"{clean}/preview", _preview),
        ("POST", f"{clean}/submit", _submit),
        ("POST", f"{clean}/relay", _relay),
        ("POST", f"{clean}/auth/device/start", _dev_start),
        ("POST", f"{clean}/auth/device/poll", _dev_poll),
    ]

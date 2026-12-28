"""Sentinel-grade GitHub Issue Reporter routes (FastAPI & aiohttp) for faserf-addon-sdk."""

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
from typing import Any

from .issue_reporter_scrum import (
    fetch_scrum_open_issues,
    normalize_target,
    post_scrum_issue,
)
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
    labels: tuple[str, ...] = ("bug",)
    oauth_client_id: str = DEFAULT_GITHUB_OAUTH_CLIENT_ID
    target: str = "github"
    scrum_url: str = ""
    scrum_token: str = ""
    scrum_ui_base_url: str = ""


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


def _make_auth_deps(auth_dep: Callable[..., Any] | None) -> list[Any]:
    from fastapi import Depends

    return [Depends(auth_dep)] if auth_dep is not None else []


class AddonIssueReporter:
    """Self-contained Sentinel-grade issue reporter usable from wheels & git subdirs."""

    def __init__(
        self,
        settings: IssueReporterSettings,
        *,
        scrum_report_fn: Callable[[dict[str, Any]], dict[str, Any]] | None = None,
        scrum_list_fn: Callable[[str, int], dict[str, Any]] | None = None,
    ) -> None:
        self.settings = settings
        self._scrum_report_fn = scrum_report_fn
        self._scrum_list_fn = scrum_list_fn
        self._redactor = SecretRedactingFilter()
        self._lock = threading.Lock()
        self._seen: dict[str, float] = {}
        self._sent: list[float] = []
        self._issues_cache: dict[str, tuple[str, float, list[dict[str, Any]]]] = {}
        self._rate_limit_until = 0.0
        self._coalesced: dict[str, tuple[ReportEvent, int, float]] = {}

    def status(self, *, linked_token: str | None = None) -> dict[str, Any]:
        tok = (linked_token or self.settings.token or "").strip()
        scrum_ok = bool(self._scrum_report_fn is not None or (self.settings.scrum_url or "").strip())
        return {
            "enabled": self.settings.enabled,
            "repo": self.settings.repo,
            "token_configured": bool(tok),
            "target": normalize_target(self.settings.target),
            "scrum_configured": scrum_ok,
            "scrum_ui_base_url": self.settings.scrum_ui_base_url,
            "app_name": self.settings.app_name,
            "app_version": self.settings.app_version,
            "max_per_hour": self.settings.max_per_hour,
            "oauth_client_id": self.settings.oauth_client_id or DEFAULT_GITHUB_OAUTH_CLIENT_ID,
        }

    def update_config(self, patch: dict[str, Any]) -> dict[str, Any]:
        if "enabled" in patch:
            self.settings.enabled = bool(patch["enabled"])
        if "target" in patch:
            self.settings.target = normalize_target(str(patch["target"]), self.settings.target)
        if "repo" in patch and str(patch["repo"]).strip():
            self.settings.repo = str(patch["repo"]).strip()
        if "scrum_url" in patch:
            self.settings.scrum_url = str(patch["scrum_url"]).strip()
        return self.status()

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

    def _submit_to_scrum(
        self,
        *,
        repo: str,
        title: str,
        body: str,
        labels: list[str],
        fingerprint: str,
        severity: str = "error",
        source_app: str = "",
        app_version: str = "",
        environment: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        payload = {
            "repo": repo,
            "title": title,
            "body": body,
            "labels": labels,
            "fingerprint": fingerprint,
            "severity": severity,
            "source_app": source_app or self.settings.app_name,
            "app_version": app_version or self.settings.app_version,
            "environment": dict(environment or {}),
        }
        if self._scrum_report_fn is not None:
            return self._scrum_report_fn(payload)
        return post_scrum_issue(self.settings.scrum_url, self.settings.scrum_token, payload)

    def _list_scrum_issues(self, *, repo: str = "", limit: int = 30) -> dict[str, Any]:
        if self._scrum_list_fn is not None:
            return self._scrum_list_fn(repo, limit)
        return fetch_scrum_open_issues(self.settings.scrum_url, self.settings.scrum_token, repo=repo, limit=limit)

    def list_open_issues(self, *, repo: str = "", token: str = "", limit: int = 30, force: bool = False, target: str = "") -> dict[str, Any]:
        eff_target = normalize_target(target or self.settings.target)
        resolved_repo = (repo or self.settings.repo).strip()
        if eff_target == "scrum":
            return self._list_scrum_issues(repo=resolved_repo, limit=limit)
        if eff_target == "both":
            scrum_res = self._list_scrum_issues(repo=resolved_repo, limit=limit)
            gh_res = self._list_open_github_issues(repo=resolved_repo, token=token, limit=limit, force=force)
            merged: list[dict[str, Any]] = []
            for item in scrum_res.get("issues") or []:
                merged.append({**item, "target": "scrum"})
            for item in gh_res.get("issues") or []:
                merged.append({**item, "target": "github"})
            return {
                "ok": bool(scrum_res.get("ok") or gh_res.get("ok")),
                "repo": resolved_repo,
                "target": "both",
                "issues": merged[: max(1, min(int(limit), 100))],
                "cached": bool(gh_res.get("cached")),
                "error": gh_res.get("error") or scrum_res.get("error"),
            }
        return self._list_open_github_issues(repo=resolved_repo, token=token, limit=limit, force=force)

    def _list_open_github_issues(self, *, repo: str = "", token: str = "", limit: int = 30, force: bool = False) -> dict[str, Any]:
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
        target_override: str | None = None,
        severity: str = "error",
        app_version: str = "",
        environment: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        if not self.settings.enabled and not force_manual:
            return {"ok": False, "status": "disabled", "error": "Auto-reporting is disabled"}
        clean_title = self.redact(title)[:120]
        clean_body = self.redact(body)[:6000]
        safe, leaks = _verify_no_leaks(clean_title, clean_body)
        if not safe:
            return {"ok": False, "status": "error", "error": f"leak_guard_blocked:{','.join(leaks)}"}
        target = (repo or self.settings.repo).strip()
        report_target = normalize_target(target_override or self.settings.target)
        clean_labels = list(labels or self.settings.labels)
        now = time.monotonic()
        with self._lock:
            self._seen = {k: v for k, v in self._seen.items() if now - v < self.settings.dedup_window_seconds}
            if fingerprint and fingerprint in self._seen and not force_manual:
                return {"ok": True, "status": "deduplicated", "fingerprint": fingerprint, "target": report_target}
            self._sent = [t for t in self._sent if now - t < 3600.0]
            if len(self._sent) >= self.settings.max_per_hour and not force_manual:
                return {"ok": False, "status": "rate_limited", "error": "Hourly limit reached", "target": report_target}
            if fingerprint:
                self._seen[fingerprint] = now
            self._sent.append(now)

        if report_target == "scrum":
            return self._submit_to_scrum(
                repo=target, title=clean_title, body=clean_body, labels=clean_labels,
                fingerprint=fingerprint, severity=severity, app_version=app_version, environment=environment,
            )

        tok = (token_override or self.settings.token).strip()
        scrum_out: dict[str, Any] | None = None
        if report_target == "both":
            scrum_out = self._submit_to_scrum(
                repo=target, title=clean_title, body=clean_body, labels=clean_labels,
                fingerprint=fingerprint, severity=severity, app_version=app_version, environment=environment,
            )
        if not target or not tok:
            if scrum_out is not None and scrum_out.get("ok"):
                return {**scrum_out, "target": "both"}
            return {"ok": True, "status": "preview", "title": clean_title, "body": clean_body, "fingerprint": fingerprint, "target": report_target, "error": "Missing repo or GitHub token"}
        headers = {"Accept": "application/vnd.github+json", "Authorization": f"Bearer {tok}", "X-GitHub-Api-Version": _API_VER, "Content-Type": "application/json", "User-Agent": f"faserf-issue-reporter/{self.settings.app_name}"}
        dup_num = self._find_duplicate(target, tok, fingerprint) if fingerprint else None
        try:
            if dup_num is not None:
                url = f"{_GITHUB_API}/repos/{target}/issues/{dup_num}/comments"
                payload = json.dumps({"body": clean_body}).encode("utf-8")
                with urllib.request.urlopen(urllib.request.Request(url, data=payload, headers=headers, method="POST"), timeout=12) as resp:
                    data = json.loads(resp.read().decode("utf-8"))
                out = {"ok": True, "status": "submitted", "commented": True, "issue_number": dup_num, "issue_url": str(data.get("html_url") or ""), "fingerprint": fingerprint, "target": report_target}
            else:
                url = f"{_GITHUB_API}/repos/{target}/issues"
                payload = json.dumps({"title": clean_title, "body": clean_body, "labels": clean_labels}).encode("utf-8")
                with urllib.request.urlopen(urllib.request.Request(url, data=payload, headers=headers, method="POST"), timeout=12) as resp:
                    data = json.loads(resp.read().decode("utf-8"))
                out = {"ok": True, "status": "submitted", "commented": False, "issue_number": int(data.get("number") or 0), "issue_url": str(data.get("html_url") or ""), "fingerprint": fingerprint, "target": report_target}
            if scrum_out is not None:
                out["issue_key"] = scrum_out.get("issue_key")
                out["scrum_url"] = scrum_out.get("scrum_url")
            return out
        except urllib.error.HTTPError as exc:
            return {"ok": False, "status": "error", "error": self.redact(_http_err_detail(exc)), "target": report_target}
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            return {"ok": False, "status": "error", "error": self.redact(str(exc)), "target": report_target}

    def submit(self, event: ReportEvent, *, force_manual: bool = False, token_override: str | None = None, target_override: str | None = None) -> dict[str, Any]:
        draft = self.build_draft(event)
        return self.submit_raw(
            repo=self.settings.repo,
            title=draft["title"],
            body=draft["body"],
            fingerprint=draft["fingerprint"],
            force_manual=force_manual,
            token_override=token_override,
            target_override=target_override,
            severity=str(event.context.get("severity") or "error"),
            environment=event.context,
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


from .issue_reporter_routers import (  # noqa: E402, F401
    make_aiohttp_issue_reporter_routes,
    make_fastapi_issue_reporter_router,
)

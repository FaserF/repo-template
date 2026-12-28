"""Sentinel-grade GitHub Device Flow, ETag open-issues cache, and Cusm-style error coalescer."""

from __future__ import annotations

import json
import os
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from collections.abc import Callable
from dataclasses import dataclass, field
from typing import Any

DEFAULT_GITHUB_OAUTH_CLIENT_ID = "Ov23liE95Rkax0xQLKIe"
DEVICE_CODE_URL = "https://github.com/login/device/code"
DEVICE_TOKEN_URL = "https://github.com/login/oauth/access_token"
GITHUB_API_BASE = "https://api.github.com"
GITHUB_API_VERSION = "2022-11-28"


def resolve_oauth_client_id(explicit: str = "") -> str:
    """Resolve GitHub OAuth Device Flow client_id (explicit -> env -> ha-sentinel default)."""
    return (
        explicit.strip()
        or os.getenv("GITHUB_OAUTH_CLIENT_ID", "").strip()
        or DEFAULT_GITHUB_OAUTH_CLIENT_ID
    )


def _http_error_summary(exc: urllib.error.HTTPError) -> str:
    raw = ""
    try:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        parsed = json.loads(raw) if raw.strip() else {}
        if isinstance(parsed, dict) and parsed.get("message"):
            return f"HTTP {exc.code}: {parsed['message']}"
    except (OSError, json.JSONDecodeError):
        raw = raw[:180]
    return f"HTTP {exc.code}: {raw.strip()[:180] or exc.reason}"


def start_device_flow(
    client_id: str = "",
    *,
    scope: str = "public_repo",
    timeout: float = 12.0,
) -> dict[str, Any]:
    """Initiate GitHub OAuth Device Flow and return user_code/device_code payload."""
    cid = resolve_oauth_client_id(client_id)
    form = urllib.parse.urlencode({"client_id": cid, "scope": scope}).encode("utf-8")
    req = urllib.request.Request(
        DEVICE_CODE_URL,
        data=form,
        headers={
            "Accept": "application/json",
            "Content-Type": "application/x-www-form-urlencoded",
            "User-Agent": "faserf-issue-reporter/1.0",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        if not isinstance(data, dict) or not data.get("device_code"):
            return {"ok": False, "error": "Invalid device code response from GitHub"}
        return {
            "ok": True,
            "client_id": cid,
            "device_code": str(data.get("device_code") or ""),
            "user_code": str(data.get("user_code") or ""),
            "verification_uri": str(
                data.get("verification_uri") or "https://github.com/login/device"
            ),
            "expires_in": int(data.get("expires_in") or 900),
            "interval": int(data.get("interval") or 5),
        }
    except urllib.error.HTTPError as exc:
        return {"ok": False, "error": _http_error_summary(exc)}
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return {"ok": False, "error": str(exc)}


def _fetch_github_user(token: str, timeout: float = 10.0) -> dict[str, Any]:
    req = urllib.request.Request(
        f"{GITHUB_API_BASE}/user",
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "X-GitHub-Api-Version": GITHUB_API_VERSION,
            "User-Agent": "faserf-issue-reporter/1.0",
        },
        method="GET",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        if isinstance(data, dict):
            return {
                "login": str(data.get("login") or ""),
                "name": str(data.get("name") or data.get("login") or ""),
                "avatar_url": str(data.get("avatar_url") or ""),
            }
    except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError):
        return {}
    return {}


def poll_device_flow(
    device_code: str,
    *,
    client_id: str = "",
    timeout: float = 12.0,
) -> dict[str, Any]:
    """Poll GitHub OAuth Device Flow once; returns user info + token on authorization."""
    clean_code = device_code.strip()
    if not clean_code:
        return {"ok": False, "status": "error", "error": "device_code is required"}
    cid = resolve_oauth_client_id(client_id)
    form = urllib.parse.urlencode(
        {
            "client_id": cid,
            "device_code": clean_code,
            "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
        }
    ).encode("utf-8")
    req = urllib.request.Request(
        DEVICE_TOKEN_URL,
        data=form,
        headers={
            "Accept": "application/json",
            "Content-Type": "application/x-www-form-urlencoded",
            "User-Agent": "faserf-issue-reporter/1.0",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        return {"ok": False, "status": "error", "error": _http_error_summary(exc)}
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return {"ok": False, "status": "error", "error": str(exc)}

    if not isinstance(data, dict):
        return {"ok": False, "status": "error", "error": "Invalid token payload"}
    token = str(data.get("access_token") or "").strip()
    if token:
        user = _fetch_github_user(token, timeout=timeout)
        return {
            "ok": True,
            "status": "authorized",
            "access_token": token,
            "token_type": str(data.get("token_type") or "bearer"),
            "scope": str(data.get("scope") or ""),
            "user": user,
        }
    err = str(data.get("error") or "unknown")
    interval = int(data.get("interval") or 5) if data.get("interval") else None
    return {
        "ok": False,
        "status": err,
        "error": str(data.get("error_description") or err),
        "interval": interval,
    }


@dataclass(slots=True)
class _IssuesCacheEntry:
    etag: str = ""
    fetched_at: float = 0.0
    issues: list[dict[str, Any]] = field(default_factory=list)


class OpenIssuesCache:
    """Thread-safe ETag + TTL + rate-limit circuit breaker for GitHub open issues."""

    def __init__(self, *, ttl_seconds: float = 300.0, app_name: str = "app") -> None:
        self.ttl_seconds = float(ttl_seconds)
        self.app_name = app_name
        self._lock = threading.Lock()
        self._cache: dict[str, _IssuesCacheEntry] = {}
        self._rate_limit_until: float = 0.0
        self._rate_limit_remaining: int | None = None

    @property
    def rate_limit_remaining(self) -> int | None:
        with self._lock:
            return self._rate_limit_remaining

    def _update_rate_limit(self, headers: Any, now: float, *, status: int = 200) -> None:
        rem_raw = str(headers.get("X-RateLimit-Remaining") or "").strip()
        rst_raw = str(headers.get("X-RateLimit-Reset") or "").strip()
        if rem_raw.isdigit():
            self._rate_limit_remaining = int(rem_raw)
        if status in (403, 429) or (rem_raw.isdigit() and int(rem_raw) == 0):
            if rst_raw.isdigit():
                self._rate_limit_until = max(self._rate_limit_until, float(int(rst_raw)))
            else:
                self._rate_limit_until = max(self._rate_limit_until, now + 300.0)

    def fetch(
        self,
        repo: str,
        *,
        token: str = "",
        limit: int = 30,
        labels: tuple[str, ...] | None = None,
        force: bool = False,
        redact_fn: Callable[[str], str] | None = None,
        now: float | None = None,
    ) -> dict[str, Any]:
        clean_repo = repo.strip()
        if not clean_repo or "/" not in clean_repo:
            return {
                "ok": False,
                "repo": clean_repo,
                "issues": [],
                "cached": False,
                "error": "Valid owner/repo is required",
            }
        safe_limit = max(1, min(int(limit), 100))
        label_param = ",".join(lbl.strip() for lbl in (labels or ()) if lbl.strip())
        cache_key = f"{clean_repo}|{safe_limit}|{label_param}"
        ts = time.time() if now is None else now
        redact = redact_fn or (lambda s: s)

        with self._lock:
            entry = self._cache.get(cache_key)
            if not force and entry is not None and (ts - entry.fetched_at) < self.ttl_seconds:
                return {
                    "ok": True,
                    "repo": clean_repo,
                    "issues": list(entry.issues),
                    "cached": True,
                    "error": None,
                }
            if ts < self._rate_limit_until:
                return {
                    "ok": entry is not None,
                    "repo": clean_repo,
                    "issues": list(entry.issues) if entry is not None else [],
                    "cached": entry is not None,
                    "error": "GitHub rate limit active; serving cached issues",
                }
            etag = entry.etag if entry is not None else ""

        params = {"state": "open", "per_page": str(safe_limit), "sort": "updated", "direction": "desc"}
        if label_param:
            params["labels"] = label_param
        url = f"{GITHUB_API_BASE}/repos/{clean_repo}/issues?{urllib.parse.urlencode(params)}"
        headers = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": GITHUB_API_VERSION,
            "User-Agent": f"faserf-issue-reporter/{self.app_name}",
        }
        if token.strip():
            headers["Authorization"] = f"Bearer {token.strip()}"
        if etag and not force:
            headers["If-None-Match"] = etag

        req = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(req, timeout=12) as resp:
                resp_headers = resp.headers
                new_etag = str(resp_headers.get("ETag") or etag)
                raw = json.loads(resp.read().decode("utf-8"))
                with self._lock:
                    self._update_rate_limit(resp_headers, ts, status=200)
                    issues = _normalize_issues(raw)
                    self._cache[cache_key] = _IssuesCacheEntry(
                        etag=new_etag, fetched_at=ts, issues=issues
                    )
                return {
                    "ok": True,
                    "repo": clean_repo,
                    "issues": list(issues),
                    "cached": False,
                    "error": None,
                }
        except urllib.error.HTTPError as exc:
            with self._lock:
                self._update_rate_limit(exc.headers or {}, ts, status=exc.code)
                if exc.code == 304 and entry is not None:
                    entry.fetched_at = ts
                    return {
                        "ok": True,
                        "repo": clean_repo,
                        "issues": list(entry.issues),
                        "cached": True,
                        "error": None,
                    }
            detail = redact(_http_error_summary(exc))
            with self._lock:
                cached = list(entry.issues) if entry is not None else None
            if cached is not None:
                return {
                    "ok": True,
                    "repo": clean_repo,
                    "issues": cached,
                    "cached": True,
                    "error": detail,
                }
            return {
                "ok": False,
                "repo": clean_repo,
                "issues": [],
                "cached": False,
                "error": detail,
            }
        except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
            detail = redact(str(exc))
            with self._lock:
                cached = list(entry.issues) if entry is not None else None
            if cached is not None:
                return {
                    "ok": True,
                    "repo": clean_repo,
                    "issues": cached,
                    "cached": True,
                    "error": detail,
                }
            return {
                "ok": False,
                "repo": clean_repo,
                "issues": [],
                "cached": False,
                "error": detail,
            }


def _normalize_issues(raw: Any) -> list[dict[str, Any]]:
    if not isinstance(raw, list):
        return []
    out: list[dict[str, Any]] = []
    for item in raw:
        if not isinstance(item, dict) or "pull_request" in item:
            continue
        labels = [
            str(lbl.get("name") or "")
            for lbl in (item.get("labels") or [])
            if isinstance(lbl, dict) and lbl.get("name")
        ]
        out.append(
            {
                "number": int(item.get("number") or 0),
                "title": str(item.get("title") or ""),
                "html_url": str(item.get("html_url") or ""),
                "state": str(item.get("state") or "open"),
                "labels": labels,
                "created_at": str(item.get("created_at") or ""),
                "updated_at": str(item.get("updated_at") or ""),
                "comments": int(item.get("comments") or 0),
            }
        )
    return out


class CoalescedErrorReporter:
    """Cusm-style error coalescer collapsing burst duplicates before submission."""

    def __init__(self, reporter: Any, *, window_seconds: float = 30.0) -> None:
        self._reporter = reporter
        self.window_seconds = float(window_seconds)
        self._lock = threading.Lock()
        self._pending: dict[str, dict[str, Any]] = {}

    def record(self, event: Any, *, now: float | None = None) -> None:
        ts = time.monotonic() if now is None else now
        fp = self._reporter.compute_fingerprint(event)
        with self._lock:
            bucket = self._pending.get(fp)
            if bucket is None:
                self._pending[fp] = {"event": event, "count": 1, "first_ts": ts, "last_ts": ts}
            else:
                bucket["count"] += 1
                bucket["last_ts"] = ts

    def flush(self, *, now: float | None = None, force: bool = False) -> list[Any]:
        ts = time.monotonic() if now is None else now
        ready: list[tuple[Any, int]] = []
        with self._lock:
            keep: dict[str, dict[str, Any]] = {}
            for fp, bucket in self._pending.items():
                if force or (ts - float(bucket["first_ts"])) >= self.window_seconds:
                    ready.append((bucket["event"], int(bucket["count"])))
                else:
                    keep[fp] = bucket
            self._pending = keep
        results: list[Any] = []
        for event, count in ready:
            if count > 1 and isinstance(getattr(event, "context", None), dict):
                event.context["coalesced_count"] = count
            results.append(self._reporter.submit_issue(event, now=ts))
        return results

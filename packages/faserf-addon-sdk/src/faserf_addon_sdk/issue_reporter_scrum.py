"""Scrum target forwarding helpers for faserf_addon_sdk issue reporter (zero raw secret leaks)."""

from __future__ import annotations

import json
import urllib.error
import urllib.parse
import urllib.request
from typing import Any


def normalize_target(raw: str | None, default: str = "github") -> str:
    val = str(raw or default or "github").strip().lower()
    return val if val in ("github", "scrum", "both") else default


def post_scrum_issue(
    scrum_url: str,
    scrum_token: str,
    payload: dict[str, Any],
    *,
    timeout: float = 12.0,
) -> dict[str, Any]:
    """POST a redacted internal issue payload to Cevlon Scrum Hub `/api/scrum/issues/report`."""
    base = str(scrum_url or "").strip().rstrip("/")
    if not base:
        return {"ok": False, "status": "error", "error": "missing_scrum_url"}
    url = base if base.endswith("/api/scrum/issues/report") else f"{base}/api/scrum/issues/report"
    headers = {"Content-Type": "application/json", "Accept": "application/json", "User-Agent": "faserf-issue-reporter"}
    tok = str(scrum_token or "").strip()
    if tok:
        headers["Authorization"] = f"Bearer {tok}"
        headers["X-Auth-Token"] = tok
    req = urllib.request.Request(
        url,
        data=json.dumps(payload, ensure_ascii=False).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
            return data if isinstance(data, dict) else {"ok": True, "status": "submitted", "target": "scrum"}
    except urllib.error.HTTPError as exc:
        return {"ok": False, "status": "error", "error": f"Scrum HTTP {exc.code}: {exc.reason}"}
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return {"ok": False, "status": "error", "error": str(exc)}


def fetch_scrum_open_issues(
    scrum_url: str,
    scrum_token: str,
    *,
    repo: str = "",
    limit: int = 30,
    timeout: float = 10.0,
) -> dict[str, Any]:
    """GET open internal Scrum issues from Cevlon Scrum Hub `/api/scrum/issues/open`."""
    base = str(scrum_url or "").strip().rstrip("/")
    if not base:
        return {"ok": False, "repo": repo, "target": "scrum", "issues": [], "cached": False, "error": "missing_scrum_url"}
    qs = urllib.parse.urlencode({"repo": repo, "limit": max(1, min(int(limit), 100))})
    url = f"{base}/api/scrum/issues/open?{qs}"
    headers = {"Accept": "application/json", "User-Agent": "faserf-issue-reporter"}
    tok = str(scrum_token or "").strip()
    if tok:
        headers["Authorization"] = f"Bearer {tok}"
        headers["X-Auth-Token"] = tok
    req = urllib.request.Request(url, headers=headers, method="GET")
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
            return data if isinstance(data, dict) else {"ok": True, "repo": repo, "target": "scrum", "issues": []}
    except urllib.error.HTTPError as exc:
        return {"ok": False, "repo": repo, "target": "scrum", "issues": [], "cached": False, "error": f"Scrum HTTP {exc.code}: {exc.reason}"}
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return {"ok": False, "repo": repo, "target": "scrum", "issues": [], "cached": False, "error": str(exc)}

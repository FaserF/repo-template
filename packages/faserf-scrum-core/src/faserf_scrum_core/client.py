"""Zero-dependency HTTP client for centralized Cevlon Scrum/Kanban Hub API."""

from __future__ import annotations

import http.client
import json
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

from .deep_links import sanitize_base_url

__all__ = ["ScrumHttpClient"]

_MAX_RESPONSE_BYTES = 10 * 1024 * 1024


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    """Block cross-origin credential forwarding redirects on authenticated API calls."""

    def redirect_request(self, req: Any, fp: Any, code: int, msg: str, headers: Any, newurl: str) -> Any:
        return None


class ScrumHttpClient:
    """Thin stdlib HTTP client talking to Cevlon Hub `/api/scrum/*` endpoints."""

    def __init__(self, base_url: str, *, token: str = "", timeout: float = 12.0) -> None:
        clean = sanitize_base_url(base_url)
        self.base_url = clean if clean.startswith(("http://", "https://")) else ""
        self.token = str(token or "").strip()
        self.timeout = max(0.5, float(timeout))
        self._opener = urllib.request.build_opener(_NoRedirectHandler())

    def _request(self, method: str, path: str, payload: dict[str, Any] | None = None) -> dict[str, Any]:
        if not self.base_url:
            return {"ok": False, "status": "error", "error": "missing_or_invalid_scrum_url"}
        url = f"{self.base_url}/{path.lstrip('/')}"
        headers = {"Accept": "application/json", "User-Agent": "faserf-scrum-core/12.5"}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
            headers["X-Auth-Token"] = self.token
        data = None
        if payload is not None:
            data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json"
        req = urllib.request.Request(url, data=data, headers=headers, method=method.upper())
        try:
            with self._opener.open(req, timeout=self.timeout) as resp:
                raw_bytes = resp.read(_MAX_RESPONSE_BYTES + 1)
                if len(raw_bytes) > _MAX_RESPONSE_BYTES:
                    return {"ok": False, "status": "error", "error": "response_too_large"}
                raw = raw_bytes.decode("utf-8", errors="replace")
                parsed = json.loads(raw) if raw.strip() else {}
                return parsed if isinstance(parsed, dict) else {"ok": True, "data": parsed}
        except urllib.error.HTTPError as exc:
            detail = f"HTTP {exc.code}: {exc.reason}"
            try:
                raw_err = exc.read(65536).decode("utf-8", errors="replace") if exc.fp else ""
                err_obj = json.loads(raw_err) if raw_err.strip() else {}
                if isinstance(err_obj, dict) and err_obj.get("error"):
                    detail = f"HTTP {exc.code}: {err_obj['error']}"
            except (OSError, ValueError):
                detail = f"HTTP {exc.code}: {exc.reason}"
            return {"ok": False, "status": "error", "error": detail}
        except (urllib.error.URLError, http.client.HTTPException, OSError, ValueError) as exc:
            return {"ok": False, "status": "error", "error": str(exc)}

    def get_state(self) -> dict[str, Any]:
        return self._request("GET", "/api/scrum/state")

    def upsert_task(self, payload: dict[str, Any]) -> dict[str, Any]:
        return self._request("POST", "/api/scrum/tasks", payload)

    def add_comment(
        self,
        key_or_id: str,
        body: str,
        *,
        visibility: str = "internal",
        kind: str = "note",
        author: str = "client",
    ) -> dict[str, Any]:
        safe_id = urllib.parse.quote(str(key_or_id), safe="")
        return self._request(
            "POST",
            f"/api/scrum/tasks/{safe_id}/comments",
            {"body": body, "visibility": visibility, "kind": kind, "author": author},
        )

    def report_issue(self, payload: dict[str, Any]) -> dict[str, Any]:
        return self._request("POST", "/api/scrum/issues/report", payload)

    def list_open_issues(self, *, repo: str = "", limit: int = 30) -> dict[str, Any]:
        qs = urllib.parse.urlencode({"repo": repo, "limit": max(1, min(int(limit), 100))})
        return self._request("GET", f"/api/scrum/issues/open?{qs}")

    def record_commits(
        self,
        *,
        repo_full_name: str,
        commits: list[dict[str, Any]],
        branch: str = "",
        repo_version: str = "",
    ) -> dict[str, Any]:
        return self._request(
            "POST",
            "/api/scrum/events/commits",
            {
                "repo_full_name": repo_full_name,
                "commits": commits,
                "branch": branch,
                "repo_version": repo_version,
            },
        )

    def promote_release(
        self,
        *,
        repo_full_name: str,
        version: str,
        channel: str = "",
        release_url: str = "",
        tag: str = "",
        issue_keys: list[str] | None = None,
    ) -> dict[str, Any]:
        payload: dict[str, Any] = {
            "repo_full_name": repo_full_name,
            "version": version,
            "channel": channel,
            "release_url": release_url,
            "tag": tag,
        }
        if issue_keys:
            payload["issue_keys"] = list(issue_keys)
        return self._request("POST", "/api/scrum/events/release", payload)

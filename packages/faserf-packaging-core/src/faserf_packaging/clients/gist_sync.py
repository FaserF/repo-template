# SPDX-License-Identifier: MIT
"""GitHub Gist Cloud Sync client, Device-Flow OAuth helper, and IssueOps contribution builder."""

from __future__ import annotations

import json
import logging
from typing import Any
from urllib.parse import quote

logger = logging.getLogger(__name__)

try:
    import requests
except ImportError:
    requests = None  # type: ignore[assignment]

GIST_API_URL = "https://api.github.com/gists"
GIST_FILENAME = "switchcraft_cloudsync.json"
GIST_DESCRIPTION = "SwitchCraft CloudSync Snapshot (secrets redacted)"
GITHUB_DEVICE_CODE_URL = "https://github.com/login/device/code"
GITHUB_ACCESS_TOKEN_URL = "https://github.com/login/oauth/access_token"
_SENSITIVE_MARKERS = ("secret", "token", "password", "api_key", "apikey", "private_key", "credential")


def _default_session() -> Any:
    if requests is None:
        raise ImportError(
            "requests is required when no http_session is supplied; install faserf-packaging-core[graph]"
        )
    return requests.Session()


def redact_secrets(obj: Any) -> Any:
    """Recursively strip sensitive keys before uploading snapshots to GitHub Gist."""
    if isinstance(obj, dict):
        cleaned: dict[str, Any] = {}
        for k, v in obj.items():
            key_lower = str(k).lower()
            if any(marker in key_lower for marker in _SENSITIVE_MARKERS):
                continue
            cleaned[str(k)] = redact_secrets(v)
        return cleaned
    if isinstance(obj, list):
        return [redact_secrets(item) for item in obj]
    return obj


def build_issueops_switch_contribution(
    entry: dict[str, Any],
    *,
    repo: str = "FaserF/smarthome-launcher",
) -> dict[str, str]:
    """Build a prefilled GitHub IssueOps URL and JSON payload for community switch contribution."""
    payload = {
        "name": str(entry.get("name") or "").strip(),
        "vendor": str(entry.get("vendor") or "").strip(),
        "installer_type": str(entry.get("installer_type") or "").strip(),
        "silent_switches": list(entry.get("silent_switches") or []),
        "uninstall_switches": list(entry.get("uninstall_switches") or []),
        "sha256": str(entry.get("sha256") or "").strip(),
        "winget_id": str(entry.get("winget_id") or "").strip(),
        "notes": str(entry.get("notes") or "").strip(),
    }
    title = f"[SwitchCraft DB] {payload['name'] or 'New Installer'}"
    body = (
        "### Community Silent Switch Contribution\n\n"
        f"```json\n{json.dumps(payload, indent=2, ensure_ascii=False)}\n```\n"
    )
    issue_url = (
        f"https://github.com/{repo}/issues/new"
        f"?labels=switchcraft-db&title={quote(title)}&body={quote(body)}"
    )
    return {"title": title, "body": body, "issue_url": issue_url}


class GistSyncClient:
    """Secret-safe GitHub Gist Cloud Sync client with OAuth Device Flow support."""

    def __init__(self, http_session: Any | None = None, timeout: int = 20) -> None:
        self._session = http_session if http_session is not None else _default_session()
        self._timeout = timeout

    @staticmethod
    def _headers(token: str) -> dict[str, str]:
        return {
            "Authorization": f"Bearer {token.strip()}",
            "Accept": "application/vnd.github+json",
        }

    def start_device_flow(self, client_id: str, *, scope: str = "gist") -> dict[str, Any]:
        resp = self._session.post(
            GITHUB_DEVICE_CODE_URL,
            headers={"Accept": "application/json"},
            data={"client_id": client_id, "scope": scope},
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json()

    def poll_device_flow(self, client_id: str, device_code: str) -> dict[str, Any]:
        resp = self._session.post(
            GITHUB_ACCESS_TOKEN_URL,
            headers={"Accept": "application/json"},
            data={
                "client_id": client_id,
                "device_code": device_code,
                "grant_type": "urn:ietf:params:oauth:grant-type:device_code",
            },
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json()

    def find_sync_gist(self, token: str) -> str | None:
        resp = self._session.get(
            GIST_API_URL,
            headers=self._headers(token),
            params={"per_page": 100},
            timeout=self._timeout,
        )
        resp.raise_for_status()
        for gist in resp.json() or []:
            files = gist.get("files") or {}
            if GIST_FILENAME in files:
                return str(gist["id"])
        return None

    def push_snapshot(
        self,
        token: str,
        snapshot: dict[str, Any],
        *,
        gist_id: str | None = None,
    ) -> dict[str, Any]:
        safe_snapshot = redact_secrets(snapshot)
        content = json.dumps(safe_snapshot, indent=2, ensure_ascii=False)
        target_id = gist_id or self.find_sync_gist(token)
        payload: dict[str, Any] = {
            "description": GIST_DESCRIPTION,
            "files": {GIST_FILENAME: {"content": content}},
        }
        if target_id:
            resp = self._session.patch(
                f"{GIST_API_URL}/{target_id}",
                headers=self._headers(token),
                json=payload,
                timeout=self._timeout,
            )
            action = "updated"
        else:
            payload["public"] = False
            resp = self._session.post(
                GIST_API_URL,
                headers=self._headers(token),
                json=payload,
                timeout=self._timeout,
            )
            action = "created"
        resp.raise_for_status()
        data = resp.json()
        return {
            "gist_id": str(data["id"]),
            "html_url": str(data.get("html_url") or ""),
            "updated_at": str(data.get("updated_at") or ""),
            "action": action,
        }

    def pull_snapshot(self, token: str, *, gist_id: str | None = None) -> dict[str, Any] | None:
        target_id = gist_id or self.find_sync_gist(token)
        if not target_id:
            return None
        resp = self._session.get(
            f"{GIST_API_URL}/{target_id}",
            headers=self._headers(token),
            timeout=self._timeout,
        )
        if resp.status_code == 404:
            return None
        resp.raise_for_status()
        data = resp.json()
        file_obj = (data.get("files") or {}).get(GIST_FILENAME) or {}
        raw_content = file_obj.get("content") or ""
        if not raw_content:
            return None
        parsed = json.loads(raw_content)
        if not isinstance(parsed, dict):
            return None
        return {
            "gist_id": str(data["id"]),
            "updated_at": str(data.get("updated_at") or ""),
            "snapshot": parsed,
        }


__all__ = [
    "GIST_FILENAME",
    "GistSyncClient",
    "build_issueops_switch_contribution",
    "redact_secrets",
]

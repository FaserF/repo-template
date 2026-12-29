"""Microsoft Graph Intune scripts, token permissions, news, and GitHub script browser mixin."""

from __future__ import annotations

import base64
import json
import logging
import xml.etree.ElementTree as ET
from typing import Any

from faserf_packaging.clients.graph_base import GRAPH_BETA

logger = logging.getLogger(__name__)

_REQUIRED_GRAPH_ROLES: tuple[str, ...] = (
    "DeviceManagementApps.ReadWrite.All",
    "DeviceManagementConfiguration.ReadWrite.All",
    "DeviceManagementScripts.ReadWrite.All",
)

_SCRIPT_ENDPOINTS: dict[str, str] = {
    "powershell": f"{GRAPH_BETA}/deviceManagement/deviceManagementScripts",
    "remediation": f"{GRAPH_BETA}/deviceManagement/deviceHealthScripts",
    "macos": f"{GRAPH_BETA}/deviceManagement/deviceShellScripts",
}


class IntuneScriptsMixin:
    """Mixin adding Intune script CRUD, JWT permission inspection, news, and GitHub browsing."""

    def create_powershell_script(
        self,
        token: str,
        name: str,
        description: str,
        script_content: str | bytes,
        *,
        run_as_account: str = "system",
    ) -> dict[str, Any]:
        payload = {
            "@odata.type": "#microsoft.graph.deviceManagementScript",
            "displayName": name,
            "description": description,
            "scriptContent": self._b64(script_content),
            "runAsAccount": run_as_account,
            "enforceSignatureCheck": False,
            "runAs32Bit": False,
        }
        resp = self._session.post(
            _SCRIPT_ENDPOINTS["powershell"],
            headers=self._headers(token),
            json=payload,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json()

    def create_remediation_script(
        self,
        token: str,
        name: str,
        description: str,
        detection_content: str | bytes,
        remediation_content: str | bytes,
        *,
        run_as_account: str = "system",
    ) -> dict[str, Any]:
        payload = {
            "@odata.type": "#microsoft.graph.deviceHealthScript",
            "displayName": name,
            "description": description,
            "detectionScriptContent": self._b64(detection_content),
            "remediationScriptContent": self._b64(remediation_content),
            "runAsAccount": run_as_account,
            "enforceSignatureCheck": False,
            "runAs32Bit": False,
            "isGlobalScript": False,
        }
        resp = self._session.post(
            _SCRIPT_ENDPOINTS["remediation"],
            headers=self._headers(token),
            json=payload,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json()

    def create_macos_shell_script(
        self,
        token: str,
        name: str,
        description: str,
        script_content: str | bytes,
        *,
        run_as_account: str = "system",
    ) -> dict[str, Any]:
        payload = {
            "@odata.type": "#microsoft.graph.deviceShellScript",
            "displayName": name,
            "description": description,
            "scriptContent": self._b64(script_content),
            "runAsAccount": run_as_account,
            "retryCount": 3,
            "blockExecutionNotifications": True,
            "executionFrequency": "PT15M",
        }
        resp = self._session.post(
            _SCRIPT_ENDPOINTS["macos"],
            headers=self._headers(token),
            json=payload,
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return resp.json()

    def list_scripts(self, token: str, kind: str = "powershell") -> list[dict[str, Any]]:
        if kind not in _SCRIPT_ENDPOINTS:
            raise ValueError(f"Unsupported script kind: {kind}")
        return self._get_paginated(token, _SCRIPT_ENDPOINTS[kind])

    def delete_script(self, token: str, script_id: str, kind: str = "powershell") -> bool:
        if kind not in _SCRIPT_ENDPOINTS:
            raise ValueError(f"Unsupported script kind: {kind}")
        resp = self._session.delete(
            f"{_SCRIPT_ENDPOINTS[kind]}/{script_id}",
            headers=self._headers(token),
            timeout=self._timeout,
        )
        resp.raise_for_status()
        return True

    @staticmethod
    def verify_token_permissions(token: str) -> dict[str, Any]:
        """Decode JWT payload roles/scopes (without returning raw token) and report missing Graph roles."""
        parts = token.split(".")
        if len(parts) < 2:
            return {"valid_jwt": False, "roles": [], "scopes": [], "missing_recommended": list(_REQUIRED_GRAPH_ROLES)}
        padded = parts[1] + "=" * ((4 - len(parts[1]) % 4) % 4)
        try:
            claims = json.loads(base64.urlsafe_b64decode(padded.encode("ascii")).decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            return {"valid_jwt": False, "roles": [], "scopes": [], "missing_recommended": list(_REQUIRED_GRAPH_ROLES)}
        roles = [str(r) for r in (claims.get("roles") or []) if str(r)]
        raw_scp = str(claims.get("scp") or "")
        scopes = [s for s in raw_scp.split() if s]
        present = set(roles) | set(scopes)
        missing = [r for r in _REQUIRED_GRAPH_ROLES if r not in present]
        return {
            "valid_jwt": True,
            "roles": sorted(roles),
            "scopes": sorted(scopes),
            "missing_recommended": missing,
            "exp": claims.get("exp"),
        }

    def fetch_intune_news(self, *, limit: int = 8) -> list[dict[str, str]]:
        """Fetch Microsoft Intune What's New RSS/Atom headlines."""
        feed_url = "https://learn.microsoft.com/en-us/mem/intune/fundamentals/whats-new"
        rss_url = "https://techcommunity.microsoft.com/t5/s/gxcuf89792/rss/board?board.id=MicrosoftEndpointManagerBlog"
        try:
            resp = self._session.get(rss_url, timeout=self._timeout)
            resp.raise_for_status()
            raw = resp.content
            if b"<!DOCTYPE" in raw.upper() or b"<!ENTITY" in raw.upper():
                return []
            root = ET.fromstring(raw)
            items: list[dict[str, str]] = []
            for item in root.findall(".//item")[: max(1, limit)]:
                items.append(
                    {
                        "title": (item.findtext("title") or "").strip(),
                        "link": (item.findtext("link") or feed_url).strip(),
                        "published": (item.findtext("pubDate") or "").strip(),
                    }
                )
            return items
        except Exception as exc:
            logger.debug("Intune news fetch failed: %s", exc)
            return []

    def list_github_scripts(
        self,
        repo: str = "FaserF/SwitchCraft",
        path: str = "scripts",
        *,
        github_token: str | None = None,
    ) -> list[dict[str, Any]]:
        """Browse script files in a GitHub repository for 1-click Intune import."""
        headers = {"Accept": "application/vnd.github+json"}
        if github_token:
            headers["Authorization"] = f"Bearer {github_token}"
        url = f"https://api.github.com/repos/{repo}/contents/{path.strip('/')}"
        resp = self._session.get(url, headers=headers, timeout=self._timeout)
        if resp.status_code == 404:
            return []
        resp.raise_for_status()
        entries = resp.json()
        if not isinstance(entries, list):
            return []
        return [
            {
                "name": str(e.get("name") or ""),
                "path": str(e.get("path") or ""),
                "download_url": str(e.get("download_url") or ""),
                "html_url": str(e.get("html_url") or ""),
                "size": int(e.get("size") or 0),
                "kind": "macos" if str(e.get("name") or "").endswith(".sh") else "powershell",
            }
            for e in entries
            if e.get("type") == "file" and str(e.get("name") or "").lower().endswith((".ps1", ".sh"))
        ]

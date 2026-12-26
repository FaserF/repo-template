"""Microsoft Graph v1.0/beta client for Intune apps, scripts, and Entra ID."""

from __future__ import annotations

import base64
import json
import logging
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any

from faserf_packaging.clients.graph_base import (
    DEFAULT_CHUNK_SIZE,
    GRAPH_BETA,
    GRAPH_V1,
    GraphBaseClient,
)
from faserf_packaging.clients.graph_entra import EntraIdMixin
from faserf_packaging.models import IntuneWinPackageResult
from faserf_packaging.packers.intunewin_packer import inspect_intunewin_metadata

logger = logging.getLogger(__name__)

_REQUIRED_GRAPH_ROLES: tuple[str, ...] = (
    "DeviceManagementApps.ReadWrite.All",
    "DeviceManagementConfiguration.ReadWrite.All",
    "Group.ReadWrite.All",
    "User.Read.All",
    "Mail.Send",
    "MailboxSettings.ReadWrite",
)

_SCRIPT_ENDPOINTS: dict[str, str] = {
    "powershell": f"{GRAPH_BETA}/deviceManagement/deviceManagementScripts",
    "remediation": f"{GRAPH_BETA}/deviceManagement/deviceHealthScripts",
    "macos": f"{GRAPH_BETA}/deviceManagement/deviceShellScripts",
}


class GraphIntuneClient(EntraIdMixin, GraphBaseClient):
    """Client for Microsoft Intune Win32/LOB apps, scripts, assignments, and Entra ID."""

    # --- Apps ---

    def create_and_upload_win32_app(
        self,
        token: str,
        package: IntuneWinPackageResult | dict[str, Any] | Path | str,
        app_info: dict[str, Any],
        *,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
    ) -> str:
        """Create Win32 LOB app metadata, upload encrypted chunks, and commit."""
        if isinstance(package, IntuneWinPackageResult):
            pkg = package
        elif isinstance(package, dict):
            raw_path = Path(str(package["output_path"]))
            setup_hint = str(package.get("setup_file") or "") or None
            pkg = inspect_intunewin_metadata(raw_path, setup_file_hint=setup_hint)
        else:
            pkg = inspect_intunewin_metadata(Path(package))

        pkg_path = Path(pkg.output_path)
        if not pkg_path.is_file():
            raise FileNotFoundError(f"IntuneWin file not found: {pkg_path}")

        display_name = app_info.get("displayName") or app_info.get("display_name") or pkg.package_name
        install_cmd = (
            app_info.get("installCommandLine")
            or app_info.get("install_command")
            or pkg.setup_file
        )
        uninstall_cmd = (
            app_info.get("uninstallCommandLine")
            or app_info.get("uninstall_command")
            or ""
        )
        base = f"{GRAPH_BETA}/deviceAppManagement"
        headers = self._headers(token)
        app_payload = {
            "@odata.type": "#microsoft.graph.win32LobApp",
            "displayName": display_name,
            "description": app_info.get("description", ""),
            "publisher": app_info.get("publisher", "Unknown"),
            "displayVersion": app_info.get("displayVersion") or app_info.get("display_version"),
            "installCommandLine": install_cmd,
            "uninstallCommandLine": uninstall_cmd,
            "applicableArchitectures": app_info.get("applicableArchitectures", "x64"),
            "fileName": pkg_path.name,
        }
        create_resp = self._session.post(
            f"{base}/mobileApps", headers=headers, json=app_payload, timeout=self._timeout
        )
        create_resp.raise_for_status()
        app_id = str(create_resp.json()["id"])

        cv_resp = self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions",
            headers=headers,
            json={},
            timeout=self._timeout,
        )
        cv_resp.raise_for_status()
        cv_id = str(cv_resp.json()["id"])

        file_size = pkg_path.stat().st_size
        file_payload = {
            "@odata.type": "#microsoft.graph.mobileAppContentFile",
            "name": pkg_path.name,
            "size": pkg.unencrypted_content_size,
            "sizeEncrypted": file_size,
            "manifest": None,
            "isDependency": False,
        }
        file_resp = self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions/{cv_id}/files",
            headers=headers,
            json=file_payload,
            timeout=self._timeout,
        )
        file_resp.raise_for_status()
        file_data = file_resp.json()
        file_id = str(file_data["id"])
        self._upload_blob_chunked(str(file_data["uploadUrl"]), pkg_path, chunk_size=chunk_size)

        self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions/{cv_id}/files/{file_id}/commit",
            headers=headers,
            json={"fileEncryptionInfo": pkg.to_graph_encryption_info()},
            timeout=self._timeout,
        ).raise_for_status()
        self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions/{cv_id}/commit",
            headers=headers,
            json={},
            timeout=self._timeout,
        ).raise_for_status()
        return app_id

    def upload_lob_msi(
        self,
        token: str,
        msi_path: str | Path,
        app_info: dict[str, Any],
        *,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
    ) -> str:
        """Create and upload an unencrypted Windows MSI Line-of-Business app."""
        path = Path(msi_path)
        if not path.is_file():
            raise FileNotFoundError(f"MSI not found: {path}")

        base = f"{GRAPH_BETA}/deviceAppManagement"
        headers = self._headers(token)
        file_size = path.stat().st_size
        payload = {
            "@odata.type": "#microsoft.graph.windowsMobileMSI",
            "displayName": app_info.get("displayName", path.stem),
            "description": app_info.get("description", ""),
            "publisher": app_info.get("publisher", "Unknown"),
            "fileName": path.name,
            "size": file_size,
            "productCode": app_info.get("productCode"),
            "productVersion": app_info.get("productVersion"),
            "identityVersion": app_info.get("productVersion"),
            "ignoreVersionDetection": False,
            "commandLine": app_info.get("installCommandLine", "/qn /norestart"),
        }
        create_resp = self._session.post(
            f"{base}/mobileApps", headers=headers, json=payload, timeout=self._timeout
        )
        create_resp.raise_for_status()
        app_id = str(create_resp.json()["id"])

        cv_resp = self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions",
            headers=headers,
            json={"@odata.type": "#microsoft.graph.mobileAppContent"},
            timeout=self._timeout,
        )
        cv_resp.raise_for_status()
        cv_id = str(cv_resp.json()["id"])

        file_resp = self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions/{cv_id}/files",
            headers=headers,
            json={
                "@odata.type": "#microsoft.graph.mobileAppContentFile",
                "name": path.name,
                "size": file_size,
                "sizeEncrypted": file_size,
                "manifest": None,
                "isDependency": False,
            },
            timeout=self._timeout,
        )
        file_resp.raise_for_status()
        file_data = file_resp.json()
        self._upload_blob_chunked(str(file_data["uploadUrl"]), path, chunk_size=chunk_size)

        self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions/{cv_id}/files/{file_data['id']}/commit",
            headers=headers,
            json={},
            timeout=self._timeout,
        ).raise_for_status()
        self._session.post(
            f"{base}/mobileApps/{app_id}/contentVersions/{cv_id}/commit",
            headers=headers,
            json={},
            timeout=self._timeout,
        ).raise_for_status()
        return app_id

    def list_apps(self, token: str, filter_query: str | None = None) -> list[dict[str, Any]]:
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps"
        params = {"$filter": filter_query} if filter_query else {"$top": "100"}
        return self._get_paginated(token, url, params=params)

    def search_store_apps(self, token: str, query: str) -> list[dict[str, Any]]:
        escaped = query.replace("'", "''")
        apps = self.list_apps(token, filter_query=f"contains(displayName,'{escaped}')")
        needle = query.lower()
        return [app for app in apps if needle in str(app.get("displayName", "")).lower()]

    # --- Assignments & Supersedence ---

    def list_app_assignments(self, token: str, app_id: str) -> list[dict[str, Any]]:
        return self._get_paginated(
            token, f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}/assignments"
        )

    def assign_to_group(
        self,
        token: str,
        app_id: str,
        group_id: str,
        intent: str = "required",
    ) -> dict[str, Any]:
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}/assignments"
        payload = {
            "target": {
                "@odata.type": "#microsoft.graph.groupAssignmentTarget",
                "groupId": group_id,
            },
            "intent": intent,
            "settings": None,
        }
        resp = self._session.post(
            url, headers=self._headers(token), json=payload, timeout=self._timeout
        )
        resp.raise_for_status()
        return resp.json() if resp.content else payload

    def delete_app_assignment(self, token: str, app_id: str, assignment_id: str) -> bool:
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}/assignments/{assignment_id}"
        resp = self._session.delete(url, headers=self._headers(token), timeout=self._timeout)
        resp.raise_for_status()
        return True

    def add_supersedence(
        self,
        token: str,
        child_app_id: str,
        parent_app_id: str,
        *,
        uninstall_previous: bool = True,
    ) -> dict[str, Any]:
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileAppRelationships"
        payload = {
            "@odata.type": "#microsoft.graph.mobileAppSupersedence",
            "sourceId": child_app_id,
            "targetId": parent_app_id,
            "targetType": "parent",
            "supersedenceType": "replace" if uninstall_previous else "update",
        }
        resp = self._session.post(
            url, headers=self._headers(token), json=payload, timeout=self._timeout
        )
        resp.raise_for_status()
        return resp.json() if resp.content else payload

    # --- Scripts (PowerShell, Remediation, macOS Shell) ---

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

    def update_app(self, token: str, app_id: str, patch: dict[str, Any]) -> dict[str, Any]:
        """Update Intune mobileApp metadata."""
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}"
        resp = self._session.patch(url, headers=self._headers(token), json=patch, timeout=self._timeout)
        resp.raise_for_status()
        return resp.json() if resp.content else {"id": app_id, **patch}

    def delete_app(self, token: str, app_id: str) -> bool:
        """Delete an Intune mobileApp by ID."""
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}"
        resp = self._session.delete(url, headers=self._headers(token), timeout=self._timeout)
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


__all__ = ["DEFAULT_CHUNK_SIZE", "GRAPH_BETA", "GRAPH_V1", "GraphIntuneClient"]

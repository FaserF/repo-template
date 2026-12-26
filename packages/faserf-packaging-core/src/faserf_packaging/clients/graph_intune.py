"""Microsoft Graph v1.0/beta client for Intune apps, scripts, and Entra ID."""

from __future__ import annotations

import logging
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

logger = logging.getLogger(__name__)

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
        package: IntuneWinPackageResult,
        app_info: dict[str, Any],
        *,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
    ) -> str:
        """Create Win32 LOB app metadata, upload encrypted chunks, and commit."""
        pkg_path = Path(package.output_path)
        if not pkg_path.is_file():
            raise FileNotFoundError(f"IntuneWin file not found: {pkg_path}")

        base = f"{GRAPH_BETA}/deviceAppManagement"
        headers = self._headers(token)
        app_payload = {
            "@odata.type": "#microsoft.graph.win32LobApp",
            "displayName": app_info.get("displayName", package.package_name),
            "description": app_info.get("description", ""),
            "publisher": app_info.get("publisher", "Unknown"),
            "displayVersion": app_info.get("displayVersion"),
            "installCommandLine": app_info.get("installCommandLine", package.setup_file),
            "uninstallCommandLine": app_info.get("uninstallCommandLine", ""),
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
            "size": package.unencrypted_content_size,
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
            json={"fileEncryptionInfo": package.to_graph_encryption_info()},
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


__all__ = ["DEFAULT_CHUNK_SIZE", "GRAPH_BETA", "GRAPH_V1", "GraphIntuneClient"]

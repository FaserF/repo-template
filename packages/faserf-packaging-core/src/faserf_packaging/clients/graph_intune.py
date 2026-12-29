"""Microsoft Graph v1.0/beta client for Intune apps, scripts, and Entra ID."""

from __future__ import annotations

import logging
import tempfile
import zipfile
from pathlib import Path
from typing import Any

from faserf_packaging.clients.graph_base import (
    DEFAULT_CHUNK_SIZE,
    GRAPH_BETA,
    GRAPH_V1,
    GraphBaseClient,
)
from faserf_packaging.clients.graph_entra import EntraIdMixin
from faserf_packaging.clients.graph_intune_scripts import IntuneScriptsMixin
from faserf_packaging.models import IntuneWinPackageResult
from faserf_packaging.packers.intunewin_packer import inspect_intunewin_metadata

logger = logging.getLogger(__name__)

_INNER_INTUNEWIN_ENTRY = "IntuneWinPackage/Contents/IntunePackage.intunewin"

_DEFAULT_WIN32_RETURN_CODES: list[dict[str, Any]] = [
    {"returnCode": 0, "type": "success"},
    {"returnCode": 1707, "type": "success"},
    {"returnCode": 3010, "type": "softReboot"},
    {"returnCode": 1641, "type": "hardReboot"},
    {"returnCode": 1618, "type": "retry"},
]


def _default_win32_detection_rules(setup_file: str) -> list[dict[str, Any]]:
    file_name = Path(setup_file).name or "setup.exe"
    return [
        {
            "@odata.type": "#microsoft.graph.win32LobAppFileSystemRule",
            "ruleType": "detection",
            "path": "%ProgramFiles%",
            "fileOrFolderName": file_name,
            "check32BitOn64System": False,
            "operationType": "exists",
            "operator": "notConfigured",
            "comparisonValue": None,
        }
    ]


class GraphIntuneClient(IntuneScriptsMixin, EntraIdMixin, GraphBaseClient):
    """Client for Microsoft Intune Win32/LOB apps, scripts, assignments, and Entra ID."""

    # --- Apps ---

    def create_and_upload_win32_app(
        self,
        token: str,
        package: IntuneWinPackageResult | dict[str, Any] | Path | str,
        app_info: dict[str, Any],
        *,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
        poll_interval_s: float = 2.0,
        poll_timeout_s: float = 300.0,
    ) -> str:
        """Create Win32 LOB app metadata, upload inner encrypted blob, poll, and commit."""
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
            app_info.get("installCommandLine") or app_info.get("install_command") or pkg.setup_file
        )
        uninstall_cmd = (
            app_info.get("uninstallCommandLine") or app_info.get("uninstall_command") or f"{pkg.setup_file} /uninstall"
        )
        setup_file = str(app_info.get("setupFilePath") or pkg.setup_file)
        run_as = str(app_info.get("runAsAccount") or "system")
        install_exp = app_info.get("installExperience") or {
            "runAsAccount": run_as,
            "deviceRestartBehavior": "suppress",
        }
        rules = app_info.get("rules") or app_info.get("detectionRules") or _default_win32_detection_rules(setup_file)
        return_codes = app_info.get("returnCodes") or list(_DEFAULT_WIN32_RETURN_CODES)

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
            "setupFilePath": setup_file,
            "installExperience": install_exp,
            "applicableArchitectures": app_info.get("applicableArchitectures", "x64"),
            "fileName": pkg_path.name,
            "rules": rules,
            "returnCodes": return_codes,
        }
        create_resp = self._session.post(
            f"{base}/mobileApps", headers=headers, json=app_payload, timeout=self._timeout
        )
        create_resp.raise_for_status()
        app_id = str(create_resp.json()["id"])

        cv_base = f"{base}/mobileApps/{app_id}/microsoft.graph.win32LobApp/contentVersions"
        try:
            cv_resp = self._session.post(cv_base, headers=headers, json={}, timeout=self._timeout)
            cv_resp.raise_for_status()
            cv_id = str(cv_resp.json()["id"])

            with tempfile.TemporaryDirectory(prefix="iw-upload-") as tmpdir:
                inner_blob_path = Path(tmpdir) / "IntunePackage.intunewin"
                with zipfile.ZipFile(pkg_path, mode="r") as outer_zip:
                    with outer_zip.open(_INNER_INTUNEWIN_ENTRY, mode="r") as src, inner_blob_path.open("wb") as dst:
                        while chunk := src.read(1024 * 1024):
                            dst.write(chunk)
                encrypted_size = inner_blob_path.stat().st_size

                file_payload = {
                    "@odata.type": "#microsoft.graph.mobileAppContentFile",
                    "name": "IntunePackage.intunewin",
                    "size": pkg.unencrypted_content_size,
                    "sizeEncrypted": encrypted_size,
                    "manifest": None,
                    "isDependency": False,
                }
                file_resp = self._session.post(
                    f"{cv_base}/{cv_id}/files",
                    headers=headers,
                    json=file_payload,
                    timeout=self._timeout,
                )
                file_resp.raise_for_status()
                file_data = file_resp.json()
                file_id = str(file_data["id"])
                file_url = f"{cv_base}/{cv_id}/files/{file_id}"

                ready_data = self._poll_content_file_state(
                    token, file_url, "azureStorageUriRequestSuccess",
                    initial_data=file_data, timeout_s=poll_timeout_s, poll_interval_s=poll_interval_s,
                )
                upload_url = str(ready_data.get("azureStorageUri") or ready_data.get("uploadUrl") or "")
                if not upload_url:
                    raise RuntimeError("Graph did not return azureStorageUri for Win32 content upload")
                self._upload_blob_chunked(upload_url, inner_blob_path, chunk_size=chunk_size)

            commit_resp = self._session.post(
                f"{file_url}/commit",
                headers=headers,
                json={"fileEncryptionInfo": pkg.to_graph_encryption_info()},
                timeout=self._timeout,
            )
            commit_resp.raise_for_status()
            self._poll_content_file_state(
                token, file_url, "commitFileSuccess",
                timeout_s=poll_timeout_s, poll_interval_s=poll_interval_s,
            )
            self._session.patch(
                f"{base}/mobileApps/{app_id}",
                headers=headers,
                json={"@odata.type": "#microsoft.graph.win32LobApp", "committedContentVersion": cv_id},
                timeout=self._timeout,
            ).raise_for_status()
        except Exception:
            try:
                self._session.delete(f"{base}/mobileApps/{app_id}", headers=headers, timeout=self._timeout)
            except Exception as cleanup_exc:
                logger.debug("Failed to roll back incomplete Win32 app %s: %s", app_id, cleanup_exc)
            raise
        return app_id

    def upload_lob_msi(
        self,
        token: str,
        msi_path: str | Path,
        app_info: dict[str, Any],
        *,
        chunk_size: int = DEFAULT_CHUNK_SIZE,
        poll_interval_s: float = 2.0,
        poll_timeout_s: float = 300.0,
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

        cv_base = f"{base}/mobileApps/{app_id}/microsoft.graph.windowsMobileMSI/contentVersions"
        try:
            cv_resp = self._session.post(
                cv_base,
                headers=headers,
                json={"@odata.type": "#microsoft.graph.mobileAppContent"},
                timeout=self._timeout,
            )
            cv_resp.raise_for_status()
            cv_id = str(cv_resp.json()["id"])

            file_resp = self._session.post(
                f"{cv_base}/{cv_id}/files",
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
            file_id = str(file_data["id"])
            file_url = f"{cv_base}/{cv_id}/files/{file_id}"

            ready_data = self._poll_content_file_state(
                token, file_url, "azureStorageUriRequestSuccess",
                initial_data=file_data, timeout_s=poll_timeout_s, poll_interval_s=poll_interval_s,
            )
            upload_url = str(ready_data.get("azureStorageUri") or ready_data.get("uploadUrl") or "")
            if not upload_url:
                raise RuntimeError("Graph did not return azureStorageUri for MSI content upload")
            self._upload_blob_chunked(upload_url, path, chunk_size=chunk_size)

            self._session.post(
                f"{file_url}/commit", headers=headers, json={}, timeout=self._timeout
            ).raise_for_status()
            self._poll_content_file_state(
                token, file_url, "commitFileSuccess",
                timeout_s=poll_timeout_s, poll_interval_s=poll_interval_s,
            )
            self._session.patch(
                f"{base}/mobileApps/{app_id}",
                headers=headers,
                json={"@odata.type": "#microsoft.graph.windowsMobileMSI", "committedContentVersion": cv_id},
                timeout=self._timeout,
            ).raise_for_status()
        except Exception:
            try:
                self._session.delete(f"{base}/mobileApps/{app_id}", headers=headers, timeout=self._timeout)
            except Exception as cleanup_exc:
                logger.debug("Failed to roll back incomplete MSI app %s: %s", app_id, cleanup_exc)
            raise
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

    def update_app(self, token: str, app_id: str, patch: dict[str, Any]) -> dict[str, Any]:
        """Update Intune mobileApp metadata (auto-resolves ``@odata.type`` when omitted)."""
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}"
        payload = dict(patch)
        if "@odata.type" not in payload:
            existing = self._session.get(url, headers=self._headers(token), params={"$select": "id"}, timeout=self._timeout)
            existing.raise_for_status()
            odata_type = existing.json().get("@odata.type")
            if odata_type:
                payload["@odata.type"] = odata_type
        resp = self._session.patch(url, headers=self._headers(token), json=payload, timeout=self._timeout)
        resp.raise_for_status()
        return resp.json() if resp.content else {"id": app_id, **payload}

    def delete_app(self, token: str, app_id: str) -> bool:
        """Delete an Intune mobileApp by ID."""
        url = f"{GRAPH_BETA}/deviceAppManagement/mobileApps/{app_id}"
        resp = self._session.delete(url, headers=self._headers(token), timeout=self._timeout)
        resp.raise_for_status()
        return True


__all__ = ["DEFAULT_CHUNK_SIZE", "GRAPH_BETA", "GRAPH_V1", "GraphIntuneClient"]

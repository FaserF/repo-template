"""Tests for Graph Intune/Exchange clients, Winget client/manifests, scripts, and security scanner."""

from __future__ import annotations

import base64
import plistlib
import xml.etree.ElementTree as ET
from pathlib import Path
from typing import Any
from urllib.parse import urlparse

import pytest
import yaml
from faserf_packaging.clients import (
    GraphExchangeClient,
    GraphIntuneClient,
    WingetClient,
)
from faserf_packaging.generators import (
    generate_intune_detection_ps1,
    generate_intune_ps1,
    generate_macos_install_sh,
    generate_macos_mobileconfig,
    generate_psadt_v4_script,
    generate_windows_sandbox_wsb,
    generate_winget_manifests,
)
from faserf_packaging.models import MacOsMetadata, WingetInstallerEntry
from faserf_packaging.packers import build_intunewin
from faserf_packaging.security import compute_file_hashes, scan_file


class FakeResponse:
    def __init__(self, json_data: Any = None, *, text: str = "", status_code: int = 200) -> None:
        self._json = json_data
        self.text = text
        self.status_code = status_code
        self.content = b"{}" if json_data is not None else text.encode("utf-8")

    def json(self) -> Any:
        return self._json

    def raise_for_status(self) -> None:
        if self.status_code >= 400:
            raise RuntimeError(f"HTTP {self.status_code}")


class FakeSession:
    def __init__(self, handler) -> None:
        self._handler = handler
        self.calls: list[tuple[str, str, dict[str, Any]]] = []

    def get(self, url: str, **kwargs: Any) -> FakeResponse:
        self.calls.append(("GET", url, kwargs))
        return self._handler("GET", url, kwargs)

    def post(self, url: str, **kwargs: Any) -> FakeResponse:
        self.calls.append(("POST", url, kwargs))
        return self._handler("POST", url, kwargs)

    def put(self, url: str, **kwargs: Any) -> FakeResponse:
        self.calls.append(("PUT", url, kwargs))
        return self._handler("PUT", url, kwargs)

    def patch(self, url: str, **kwargs: Any) -> FakeResponse:
        self.calls.append(("PATCH", url, kwargs))
        return self._handler("PATCH", url, kwargs)

    def delete(self, url: str, **kwargs: Any) -> FakeResponse:
        self.calls.append(("DELETE", url, kwargs))
        return self._handler("DELETE", url, kwargs)


def test_graph_intune_client_chunked_upload_and_crud(tmp_path: Path) -> None:
    src = tmp_path / "src"
    src.mkdir()
    (src / "setup.exe").write_bytes(b"A" * 1024)
    pkg = build_intunewin(src, "setup.exe", tmp_path / "out")

    poll_counts: dict[str, int] = {"uri": 0, "commit": 0}
    committed = False

    def handler(method: str, url: str, kwargs: dict[str, Any]) -> FakeResponse:
        nonlocal committed
        if url.endswith("/oauth2/v2.0/token"):
            return FakeResponse({"access_token": "tok-123"})
        if method == "POST" and url.endswith("/mobileApps"):
            return FakeResponse({"id": "app-1"})
        if method == "POST" and url.endswith("/contentVersions"):
            return FakeResponse({"id": "cv-1"})
        if method == "POST" and url.endswith("/files"):
            committed = False
            return FakeResponse({"id": "file-1", "uploadState": "azureStorageUriRequestPending"})
        if method == "GET" and url.endswith("/files/file-1"):
            if not committed:
                poll_counts["uri"] += 1
                if poll_counts["uri"] < 2:
                    return FakeResponse({"id": "file-1", "uploadState": "azureStorageUriRequestPending"})
                return FakeResponse(
                    {
                        "id": "file-1",
                        "uploadState": "azureStorageUriRequestSuccess",
                        "azureStorageUri": "https://blob.example/upload?sas=1",
                    }
                )
            poll_counts["commit"] += 1
            if poll_counts["commit"] < 2:
                return FakeResponse({"id": "file-1", "uploadState": "commitFilePending"})
            return FakeResponse({"id": "file-1", "uploadState": "commitFileSuccess"})
        if method == "PUT":
            return FakeResponse({})
        if method == "POST" and url.endswith("/files/file-1/commit"):
            committed = True
            return FakeResponse({})
        if method == "PATCH" and url.endswith("/mobileApps/app-1"):
            return FakeResponse({"id": "app-1"})
        if method == "GET" and "/mobileApps" in url and "/assignments" not in url:
            return FakeResponse({"value": [{"id": "app-1", "displayName": "Demo Tool"}]})
        if url.endswith("/assignments"):
            if method == "GET":
                return FakeResponse({"value": [{"id": "assign-1"}]})
            return FakeResponse({"id": "assign-2"})
        if method == "DELETE" and "/assignments/" in url:
            return FakeResponse({}, status_code=204)
        if url.endswith("/mobileAppRelationships"):
            return FakeResponse({"id": "rel-1"})
        if "deviceManagementScripts" in url or "deviceHealthScripts" in url or "deviceShellScripts" in url:
            if method == "GET":
                return FakeResponse({"value": [{"id": "scr-1"}]})
            if method == "DELETE":
                return FakeResponse({}, status_code=204)
            return FakeResponse({"id": "scr-new"})
        if "/groups" in url:
            if method == "GET":
                return FakeResponse({"value": [{"id": "grp-1"}]})
            if method == "DELETE":
                return FakeResponse({}, status_code=204)
            return FakeResponse({"id": "grp-new"})
        if "/users" in url:
            return FakeResponse({"value": [{"id": "usr-1", "displayName": "Alice"}]})
        return FakeResponse({})

    session = FakeSession(handler)
    client = GraphIntuneClient(http_session=session)
    token = client.authenticate("tenant", "cid", "secret")
    assert token == "tok-123"

    # Force multi-chunk block upload by passing a small chunk_size.
    app_id = client.create_and_upload_win32_app(
        token,
        pkg,
        {"displayName": "Demo Tool", "publisher": "Example"},
        chunk_size=128,
        poll_interval_s=0.0,
    )
    assert app_id == "app-1"
    create_payload = [kw["json"] for m, u, kw in session.calls if m == "POST" and u.endswith("/mobileApps")][0]
    assert create_payload["setupFilePath"] == "setup.exe"
    assert create_payload["installExperience"]["runAsAccount"] == "system"
    assert len(create_payload["rules"]) == 1
    assert len(create_payload["returnCodes"]) >= 5
    file_payload = [kw["json"] for m, u, kw in session.calls if m == "POST" and u.endswith("/files")][0]
    assert file_payload["name"] == "IntunePackage.intunewin"
    assert file_payload["sizeEncrypted"] == pkg.encrypted_size
    assert file_payload["sizeEncrypted"] < Path(pkg.output_path).stat().st_size
    patch_calls = [kw["json"] for m, u, kw in session.calls if m == "PATCH" and u.endswith("/mobileApps/app-1")]
    assert patch_calls[0]["committedContentVersion"] == "cv-1"
    assert not any(m == "POST" and u.endswith("/contentVersions/cv-1/commit") for m, u, _ in session.calls)
    assert any(m == "POST" and "/microsoft.graph.win32LobApp/contentVersions" in u for m, u, _ in session.calls)
    assert any(m == "POST" and "/microsoft.graph.windowsMobileMSI/contentVersions" in u for m, u, _ in session.calls) is False
    put_urls = [u for m, u, _ in session.calls if m == "PUT"]
    assert any("comp=block" in u for u in put_urls)
    assert any("comp=blocklist" in u for u in put_urls)

    # LOB MSI upload helper
    msi = tmp_path / "demo.msi"
    msi.write_bytes(b"fake-msi")
    assert (
        client.upload_lob_msi(
            token, msi, {"displayName": "Demo MSI", "productCode": "{1}"}, poll_interval_s=0.0
        )
        == "app-1"
    )

    assert len(client.search_store_apps(token, "demo")) == 1
    assert client.assign_to_group(token, "app-1", "grp-1")["id"] == "assign-2"
    assert client.delete_app_assignment(token, "app-1", "assign-1") is True
    assert client.add_supersedence(token, "app-2", "app-1")["id"] == "rel-1"

    ps = client.create_powershell_script(token, "PS", "desc", "Write-Host 'hi'")
    assert ps["id"] == "scr-new"
    ps_call_payload = [kw["json"] for m, u, kw in session.calls if m == "POST" and u.endswith("/deviceManagementScripts")][0]
    assert base64.b64decode(ps_call_payload["scriptContent"]).decode("utf-8") == "Write-Host 'hi'"

    assert client.create_remediation_script(token, "Rem", "d", "exit 0", "exit 0")["id"] == "scr-new"
    assert client.create_macos_shell_script(token, "Mac", "d", "#!/bin/bash")["id"] == "scr-new"
    assert len(client.list_scripts(token, "powershell")) == 1
    assert client.delete_script(token, "scr-1", "macos") is True

    assert len(client.list_groups(token)) == 1
    assert client.create_group(token, "Test Group", "desc")["id"] == "grp-new"
    assert client.add_group_member(token, "grp-1", "usr-1") is True
    assert client.remove_group_member(token, "grp-1", "usr-1") is True
    assert client.delete_group(token, "grp-1") is True
    assert client.search_users(token, "Alice")[0]["id"] == "usr-1"


def test_graph_exchange_client() -> None:
    def handler(method: str, url: str, kwargs: dict[str, Any]) -> FakeResponse:
        if url.endswith("/sendMail"):
            return FakeResponse({}, status_code=202)
        if url.endswith("/messages"):
            return FakeResponse({"value": [{"subject": "Hello"}]})
        if url.endswith("/automaticRepliesSetting"):
            return FakeResponse({"status": "disabled"})
        if url.endswith("/mailboxSettings") and method == "PATCH":
            return FakeResponse({}, status_code=200)
        if url.endswith("/delegates"):
            return FakeResponse({"value": [{"id": "del-1"}]})
        if "getEmailActivityCounts" in url:
            csv_text = "\ufeffReport Date,Send,Receive,Read\n2026-12-25,12,34,20\n"
            return FakeResponse(None, text=csv_text)
        return FakeResponse({})

    client = GraphExchangeClient(http_session=FakeSession(handler))
    assert client.send_test_email("tok", "a@example.com", "b@example.com") is True
    assert client.search_messages("tok", "a@example.com", "Hello")[0]["subject"] == "Hello"
    assert client.get_oof_settings("tok", "a@example.com")["status"] == "disabled"
    assert client.set_oof_settings("tok", "a@example.com", {"status": "alwaysEnabled"}) is True
    assert client.get_delegates("tok", "a@example.com")[0]["id"] == "del-1"
    stats = client.get_mail_traffic_stats("tok", period="D7")
    assert stats == [{"date": "2026-12-25", "sent": 12, "received": 34, "read": 20}]


def test_winget_client_and_manifest_generator(tmp_path: Path) -> None:
    def handler(method: str, url: str, kwargs: dict[str, Any]) -> FakeResponse:
        if url.endswith("/packages"):
            return FakeResponse(
                {
                    "Packages": [
                        {
                            "Id": "Example.Tool",
                            "Versions": ["1.2.0"],
                            "Latest": {"Name": "Tool", "Publisher": "Example", "License": "MIT"},
                        }
                    ]
                }
            )
        if "/packages/Example/Tool" in url:
            return FakeResponse(
                {
                    "Package": {
                        "Id": "Example.Tool",
                        "Versions": ["1.2.0", "1.1.0"],
                        "Latest": {"Name": "Tool", "Publisher": "Example"},
                    }
                }
            )
        if (urlparse(url).hostname or "").lower() == "api.github.com":
            return FakeResponse([{"name": "1.2.0", "type": "dir"}, {"name": "README.md", "type": "file"}])
        return FakeResponse({}, status_code=404)

    wc = WingetClient(http_session=FakeSession(handler))
    hits = wc.search_packages("Tool")
    assert len(hits) == 1 and hits[0].package_identifier == "Example.Tool"
    pkg = wc.get_package("Example.Tool")
    assert pkg is not None and pkg.latest_version == "1.2.0"
    assert wc.lookup_winget_pkgs_versions("Example.Tool") == ["1.2.0"]

    sha = "a" * 64
    bundle = generate_winget_manifests(
        package_identifier="Example.Tool",
        package_version="1.2.0",
        publisher="Example",
        package_name="Tool",
        short_description="Handy CLI tool",
        license_name="MIT",
        installers=[
            WingetInstallerEntry(
                architecture="x64",
                installer_url="https://example.com/tool-1.2.0.exe",
                installer_sha256=sha,
                installer_type="inno",
                scope="machine",
            )
        ],
        output_base_dir=tmp_path,
    )
    assert len(bundle.files) == 3
    assert bundle.output_dir is not None
    inst_yaml = yaml.safe_load(bundle.files["Example.Tool.installer.yaml"])
    assert inst_yaml["Installers"][0]["InstallerSha256"] == sha.upper()
    assert (Path(bundle.output_dir) / "Example.Tool.yaml").is_file()

    with pytest.raises(ValueError, match="64-character hex digest"):
        generate_winget_manifests(
            package_identifier="Example.Tool",
            package_version="1.2.0",
            publisher="Example",
            package_name="Tool",
            short_description="Handy CLI tool",
            license_name="MIT",
            installers=[
                WingetInstallerEntry(
                    architecture="x64",
                    installer_url="https://example.com/tool.exe",
                    installer_sha256="bad-hash",
                    installer_type="exe",
                )
            ],
        )


def test_script_generators_no_legacy_company_token() -> None:
    ps1 = generate_intune_ps1(
        app_name="Example Tool",
        installer_file="setup.exe",
        install_args="/S",
        publisher="Example Corp",
        version="1.0.0",
    )
    det = generate_intune_detection_ps1(app_name="Example Tool", min_version="1.0.0")
    psadt = generate_psadt_v4_script(
        app_vendor="Example Corp",
        app_name="Example Tool",
        app_version="1.0.0",
        installer_file="setup.msi",
        install_args="/qn /norestart",
    )
    mac_sh = generate_macos_install_sh(
        MacOsMetadata(
            file_path="/tmp/example.pkg",
            package_kind="pkg",
            bundle_id="com.example.tool",
            product_name="Example Tool",
            product_version="1.0.0",
        )
    )
    mobileconfig = generate_macos_mobileconfig(
        identifier="com.example.firewall",
        display_name="Firewall Policy",
        payload_content={"EnableFirewall": True},
        organization="Example Corp",
    )
    wsb = generate_windows_sandbox_wsb(
        mapped_folders=[{"host_folder": "C:\\Packages", "sandbox_folder": "C:\\Sandbox"}],
        logon_command="powershell.exe -File C:\\Sandbox\\install.ps1",
        networking=False,
    )

    for artifact in (ps1, det, psadt, mac_sh, mobileconfig, wsb):
        assert "PARI" not in artifact.upper()

    assert "Write-CMTraceLog" in ps1
    assert "Open-ADTSession" in psadt
    assert "Start-ADTMsiProcess" in psadt
    assert "set -euo pipefail" in mac_sh
    parsed_plist = plistlib.loads(mobileconfig.encode("utf-8"))
    assert parsed_plist["PayloadContent"][0]["EnableFirewall"] is True
    wsb_root = ET.fromstring(wsb)
    assert wsb_root.findtext("Networking") == "Disable"
    assert wsb_root.findtext("MappedFolders/MappedFolder/ReadOnly") == "true"


def test_security_scanner_hashes_osv_and_virustotal(tmp_path: Path) -> None:
    target = tmp_path / "sample.bin"
    target.write_bytes(b"hello-packaging")
    hashes = compute_file_hashes(target)
    assert len(hashes["sha256"]) == 64
    assert len(hashes["sha1"]) == 40
    assert len(hashes["md5"]) == 32

    def handler(method: str, url: str, kwargs: dict[str, Any]) -> FakeResponse:
        if "api.osv.dev" in url:
            return FakeResponse(
                {
                    "results": [
                        {
                            "vulns": [
                                {
                                    "id": "GHSA-1234",
                                    "aliases": ["CVE-2026-0001"],
                                    "summary": "Example vuln",
                                    "database_specific": {"severity": "HIGH"},
                                }
                            ]
                        }
                    ]
                }
            )
        vt_host = (urlparse(url).hostname or "").lower()
        if vt_host == "virustotal.com" or vt_host.endswith(".virustotal.com"):
            return FakeResponse(
                {"data": {"attributes": {"last_analysis_stats": {"malicious": 2, "suspicious": 0, "harmless": 60}}}}
            )
        return FakeResponse({}, status_code=404)

    # Without VT key: gracefully skips VirusTotal.
    report_no_vt = scan_file(
        target,
        packages=[{"name": "demo", "version": "1.0.0", "ecosystem": "PyPI"}],
        http_session=FakeSession(handler),
    )
    assert report_no_vt.osv_checked is True
    assert report_no_vt.virustotal_checked is False
    assert report_no_vt.virustotal_skipped_reason is not None
    assert len(report_no_vt.findings) == 1
    assert report_no_vt.findings[0].finding_id == "CVE-2026-0001"

    # With VT key: parses detections.
    report_vt = scan_file(
        target,
        virustotal_api_key="test-key",
        http_session=FakeSession(handler),
    )
    assert report_vt.virustotal_checked is True
    assert report_vt.virustotal_stats["malicious"] == 2
    assert report_vt.findings[0].source == "virustotal"
    assert report_vt.findings[0].severity == "HIGH"


def test_ai_advisor_switchcraft_key_aliases() -> None:
    from faserf_packaging.ai_advisor import advise_packaging

    res = advise_packaging(
        [{"role": "user", "content": "Suggest a detection rule"}],
        {
            "engine": "msi",
            "filename": "tool.msi",
            "silent_install": "/qn /norestart",
            "msi_product_code": "{12345678-1234-1234-1234-1234567890AB}",
        },
    )
    assert "{12345678-1234-1234-1234-1234567890AB}" in res["reply"]
    assert "tool.msi" in res["reply"]
    assert res["suggested_switches"] == ["/qn", "/norestart"]


def test_macos_sh_escapes_metacharacters() -> None:
    script = generate_macos_install_sh(
        MacOsMetadata(
            file_path="/tmp/bad$(id).pkg",
            package_kind="pkg",
            bundle_id="com.example.bad",
            product_name='App "quoted" $(uname)',
            product_version="1.0.0",
        )
    )
    assert "installer -pkg 'bad$(id).pkg' -target /" in script
    assert "log 'Starting installation of App \"quoted\" $(uname) (1.0.0)'" in script


def test_winget_hash_redirect_cap(monkeypatch: pytest.MonkeyPatch) -> None:
    from faserf_packaging.clients import winget_client

    monkeypatch.setattr(winget_client, "_validate_public_https_url", lambda u: u)

    class LoopResp:
        status_code = 302
        headers = {"Location": "https://example.com/loop.exe"}

        def __enter__(self) -> LoopResp:
            return self

        def __exit__(self, *args: object) -> bool:
            return False

    class LoopSession:
        def get(self, url: str, **kwargs: Any) -> LoopResp:
            return LoopResp()

    with pytest.raises(ValueError, match="Too many HTTP redirects"):
        winget_client.compute_remote_installer_sha256(
            "https://example.com/start.exe",
            http_session=LoopSession(),
            max_redirects=2,
        )

# SPDX-License-Identifier: MIT
"""Parity tests for upgraded faserf-packaging-core analyzers, packers, clients, AI & CLI."""

from __future__ import annotations

import base64
import json
import zipfile
from pathlib import Path
from typing import Any

import pytest
from faserf_packaging.ai_advisor import advise_packaging
from faserf_packaging.analyzers import (
    ArchiveInspector,
    MacOsAnalyzer,
    check_file_integrity,
    explain_switches,
)
from faserf_packaging.cli import main as cli_main
from faserf_packaging.clients.gist_sync import (
    GIST_FILENAME,
    GistSyncClient,
    build_issueops_switch_contribution,
    redact_secrets,
)
from faserf_packaging.clients.graph_exchange import GraphExchangeClient
from faserf_packaging.clients.graph_intune import GraphIntuneClient
from faserf_packaging.clients.winget_client import (
    WingetClient,
    build_winget_export_json,
)
from faserf_packaging.packers import (
    build_intunemac,
    build_intunewin,
    inspect_intunewin_metadata,
    verify_and_decrypt_intunewin,
)
from faserf_packaging.security.scanner import parse_osv_package_spec, query_osv_batch


class _FakeResp:
    def __init__(self, payload: Any = None, *, status: int = 200, text: str = "", content: bytes = b"") -> None:
        self._payload = payload
        self.status_code = status
        self.text = text
        self.content = content or (json.dumps(payload).encode("utf-8") if payload is not None else b"")

    def json(self) -> Any:
        return self._payload

    def raise_for_status(self) -> None:
        if self.status_code >= 400:
            raise RuntimeError(f"HTTP {self.status_code}")


class _FakeSession:
    def __init__(self, handler: Any) -> None:
        self._handler = handler
        self.calls: list[tuple[str, str, dict[str, Any]]] = []

    def get(self, url: str, **kwargs: Any) -> _FakeResp:
        self.calls.append(("GET", url, kwargs))
        return self._handler("GET", url, kwargs)

    def post(self, url: str, **kwargs: Any) -> _FakeResp:
        self.calls.append(("POST", url, kwargs))
        return self._handler("POST", url, kwargs)

    def patch(self, url: str, **kwargs: Any) -> _FakeResp:
        self.calls.append(("PATCH", url, kwargs))
        return self._handler("PATCH", url, kwargs)

    def put(self, url: str, **kwargs: Any) -> _FakeResp:
        self.calls.append(("PUT", url, kwargs))
        return self._handler("PUT", url, kwargs)

    def delete(self, url: str, **kwargs: Any) -> _FakeResp:
        self.calls.append(("DELETE", url, kwargs))
        return self._handler("DELETE", url, kwargs)


def test_integrity_and_sfx_burn_and_explanations(tmp_path: Path) -> None:
    html_fake = tmp_path / "setup.exe"
    html_fake.write_bytes(b"<!DOCTYPE html><html>error</html>")
    res = check_file_integrity(html_fake)
    assert res["is_corrupted"] is True

    burn_exe = tmp_path / "bundle.exe"
    burn_exe.write_bytes(
        b"MZ"
        + b"\x00" * 64
        + b'.wixburn <MsiPackage Id="CoreSetup.msi" InstallArguments="/qn /norestart" /> SilentModeDisabled'
    )
    insp = ArchiveInspector().inspect(burn_exe)
    assert insp.wrapper_type == "WiX Burn Bundle"
    assert "CoreSetup.msi" in insp.installer_entries
    assert insp.silent_disabled_reason is not None

    explained = explain_switches(["/VERYSILENT", "/NORESTART", "/qn"], "Inno Setup")
    assert len(explained) == 3
    assert "Inno Setup" in explained[0]["meaning"]


def test_dmg_embedded_plist_and_intunemac(tmp_path: Path) -> None:
    plist = (
        b'<?xml version="1.0" encoding="UTF-8"?>'
        b'<plist version="1.0"><dict>'
        b"<key>CFBundleIdentifier</key><string>com.example.demo</string>"
        b"<key>CFBundleShortVersionString</key><string>2.4.1</string>"
        b"<key>CFBundleName</key><string>DemoApp</string>"
        b"</dict></plist>"
    )
    dmg = tmp_path / "DemoApp.dmg"
    dmg.write_bytes(b"\x00" * 128 + plist + b"\x00" * 512 + b"koly")
    meta = MacOsAnalyzer().analyze(dmg)
    assert meta.bundle_id == "com.example.demo"
    assert meta.product_version == "2.4.1"
    assert meta.confidence >= 0.85

    out_mac = build_intunemac(dmg, tmp_path / "DemoApp.intunemac")
    assert out_mac.is_file()
    with zipfile.ZipFile(out_mac) as zf:
        assert "IntuneMacPackage/Contents/DemoApp.dmg" in zf.namelist()
        assert "IntuneMacPackage/Metadata/Detection.xml" in zf.namelist()


def test_intunewin_stream_and_metadata_inspect_and_graph_dict_accept(tmp_path: Path) -> None:
    src = tmp_path / "src"
    src.mkdir()
    (src / "setup.exe").write_bytes(b"MZ" + b"A" * 5000)
    pkg = build_intunewin(src, "setup.exe", tmp_path / "out", package_name="DemoPkg")
    verified = verify_and_decrypt_intunewin(pkg.output_path)
    assert verified["valid"] is True

    inspected = inspect_intunewin_metadata(pkg.output_path)
    assert inspected.package_name == "DemoPkg"
    assert inspected.unencrypted_content_size == pkg.unencrypted_content_size
    assert inspected.encryption_key_b64 == pkg.encryption_key_b64

    captured_names: list[str] = []

    def handler(method: str, url: str, kwargs: dict[str, Any]) -> _FakeResp:
        if method == "POST" and url.endswith("/mobileApps"):
            captured_names.append(kwargs["json"]["displayName"])
            return _FakeResp({"id": "app-1"})
        if method == "POST" and url.endswith("/contentVersions"):
            return _FakeResp({"id": "cv-1"})
        if method == "POST" and url.endswith("/files"):
            return _FakeResp({"id": "f-1", "uploadUrl": "https://storage.example/upload"})
        return _FakeResp({})

    client = GraphIntuneClient(http_session=_FakeSession(handler))
    app_id = client.create_and_upload_win32_app(
        "tok",
        {"output_path": pkg.output_path, "setup_file": "setup.exe"},
        {"display_name": "SnakeCase Name"},
    )
    assert app_id == "app-1"
    assert captured_names == ["SnakeCase Name"]


def test_osv_non_pypi_ecosystem_and_jwt_permissions() -> None:
    assert parse_osv_package_spec("npm:lodash@4.17.20") == {"name": "lodash", "version": "4.17.20", "ecosystem": "npm"}
    assert parse_osv_package_spec("openssl@3.0.12") == {"name": "openssl", "version": "3.0.12"}

    seen_queries: list[dict[str, Any]] = []

    def handler(_m: str, _u: str, kw: dict[str, Any]) -> _FakeResp:
        seen_queries.extend(kw["json"]["queries"])
        return _FakeResp({"results": [{"vulns": []}, {"vulns": []}]})

    query_osv_batch(
        [{"name": "openssl", "version": "3.0.12"}, {"name": "lodash", "version": "4.17.20", "ecosystem": "npm"}],
        http_session=_FakeSession(handler),
    )
    assert "ecosystem" not in seen_queries[0]["package"]
    assert seen_queries[1]["package"]["ecosystem"] == "npm"

    payload_b64 = base64.urlsafe_b64encode(json.dumps({"roles": ["DeviceManagementApps.ReadWrite.All"]}).encode()).decode().rstrip("=")
    perms = GraphIntuneClient.verify_token_permissions(f"hdr.{payload_b64}.sig")
    assert perms["valid_jwt"] is True
    assert "DeviceManagementApps.ReadWrite.All" in perms["roles"]
    assert "Mail.Send" in perms["missing_recommended"]


def test_winget_offline_fallback_and_export_and_exchange_graph() -> None:
    def fail_handler(_m: str, _u: str, _kw: dict[str, Any]) -> _FakeResp:
        raise ConnectionError("offline")

    wg = WingetClient(http_session=_FakeSession(fail_handler))
    hits = wg.search_packages("7-Zip")
    assert any(h.package_identifier == "7zip.7zip" and h.source == "offline_catalog" for h in hits)
    exported = build_winget_export_json(["7zip.7zip", "Git.Git", "7zip.7zip"])
    assert len(exported["Sources"][0]["Packages"]) == 2

    def ex_handler(method: str, url: str, _kw: dict[str, Any]) -> _FakeResp:
        if method == "GET" and url.endswith("/users"):
            return _FakeResp({"value": [{"id": "u1", "mail": "a@example.org"}]})
        if method == "GET" and url.endswith("/mailboxSettings"):
            return _FakeResp({"userPurpose": "shared"})
        if method == "GET" and url.endswith("/mailFolders"):
            return _FakeResp({"value": [{"displayName": "Inbox", "totalItemCount": 12}]})
        if method == "POST" and url.endswith("/groups"):
            return _FakeResp({"id": "g1", "displayName": "Helpdesk"})
        return _FakeResp({"id": "u1", "mail": "a@example.org"})

    ex = GraphExchangeClient(http_session=_FakeSession(ex_handler))
    assert len(ex.list_mailboxes("tok")) == 1
    details = ex.get_mailbox_details("tok", "a@example.org")
    assert details["settings"]["userPurpose"] == "shared"
    assert ex.create_group_mailbox("tok", display_name="Helpdesk", mail_nickname="helpdesk")["id"] == "g1"


def test_gist_sync_redaction_issueops_ai_and_cli(capsys: pytest.CaptureFixture[str]) -> None:
    cleaned = redact_secrets({"theme": "dark", "intune_client_secret": "abc", "nested": {"api_key": "xyz", "ok": 1}})
    assert cleaned == {"theme": "dark", "nested": {"ok": 1}}

    captured_body: dict[str, Any] = {}

    def gist_handler(method: str, url: str, kw: dict[str, Any]) -> _FakeResp:
        if method == "GET" and url.endswith("/gists"):
            return _FakeResp([])
        if method == "POST" and url.endswith("/gists"):
            captured_body.update(kw["json"])
            return _FakeResp({"id": "gist-99", "html_url": "https://gist.github.com/gist-99", "updated_at": "2026-12-26T00:00:00Z"})
        return _FakeResp({"id": "gist-99", "files": {GIST_FILENAME: {"content": '{"theme":"dark"}'}}})

    gist = GistSyncClient(http_session=_FakeSession(gist_handler))
    res = gist.push_snapshot("tok", {"theme": "dark", "github_gist_token": "MUST_STRIP"})
    assert res["action"] == "created"
    assert "MUST_STRIP" not in captured_body["files"][GIST_FILENAME]["content"]

    issue = build_issueops_switch_contribution({"name": "Demo", "silent_switches": ["/S"]})
    assert "switchcraft-db" in issue["issue_url"]

    advice = advise_packaging([{"role": "user", "content": "Why exit code 1603?"}], {"installer_type": "MSI Database"})
    assert "1603" in advice["reply"]
    assert advice["source"] == "offline_heuristic"

    rc = cli_main(["--json", "explain-switches", "/qn", "/norestart"])
    assert rc == 0
    out = json.loads(capsys.readouterr().out)
    assert len(out) == 2

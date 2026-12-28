"""Tests for reusable scripts/windows-packaging/*.ps1 parameterized via app-identity.json."""

from __future__ import annotations

import json
import shutil
import subprocess
from pathlib import Path

import pytest

PACKAGING_DIR = Path(__file__).resolve().parent
APP_IMAGE = PACKAGING_DIR / "app-image.ps1"
INSTALLER = PACKAGING_DIR / "build-installer.ps1"
MSIX = PACKAGING_DIR / "build-msix.ps1"

SAMPLE_IDENTITY = {
    "appName": "FaserF Demo Studio",
    "appId": "FaserF.DemoStudio",
    "exeName": "DemoStudio.exe",
    "publisher": "FaserF",
    "urlScheme": "faserf-demo",
    "version": "1.2.3",
    "installerGuid": "11111111-2222-3333-4444-555555555555",
    "description": "Demo Desktop App",
}


def _find_powershell() -> str | None:
    return shutil.which("pwsh") or shutil.which("powershell")


def test_scripts_exist_and_are_parameterized() -> None:
    for script in (APP_IMAGE, INSTALLER, MSIX):
        assert script.is_file()
        text = script.read_text(encoding="utf-8")
        assert "Identity" in text


def test_emit_inno_setup_and_msix_manifest_from_identity(tmp_path: Path) -> None:
    ps = _find_powershell()
    if ps is None:
        pytest.skip("PowerShell not available on host")

    id_file = tmp_path / "app-identity.json"
    id_file.write_text(json.dumps(SAMPLE_IDENTITY), encoding="utf-8")
    out_dir = tmp_path / "out"

    res_iss = subprocess.run(
        [
            ps,
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(INSTALLER),
            "-IdentityPath",
            str(id_file),
            "-OutputDir",
            str(out_dir),
            "-EmitScriptOnly",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert res_iss.returncode == 0, res_iss.stderr
    iss_text = (out_dir / "setup.iss").read_text(encoding="utf-8-sig")
    assert 'Name "FaserF Demo Studio"' in iss_text
    assert 'ExeName "DemoStudio.exe"' in iss_text
    assert "Software\\Classes\\faserf-demo" in iss_text
    assert 'AppUserModelID: "FaserF.DemoStudio"' in iss_text

    res_msix = subprocess.run(
        [
            ps,
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(MSIX),
            "-IdentityPath",
            str(id_file),
            "-OutputDir",
            str(out_dir),
            "-EmitManifestOnly",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert res_msix.returncode == 0, res_msix.stderr
    manifest_text = (out_dir / "AppxManifest.x64.xml").read_text(encoding="utf-8")
    assert 'Name="FaserF.DemoStudio"' in manifest_text
    assert 'Version="1.2.3.0"' in manifest_text
    assert 'Executable="DemoStudio.exe"' in manifest_text
    assert 'Protocol Name="faserf-demo"' in manifest_text
    assert "UninstallLegacyApp" not in iss_text


@pytest.mark.parametrize(
    ("raw_version", "expected_display", "expected_numeric"),
    [
        ("1.2.3-beta.1", "1.2.3-beta.1", "1.2.3"),
        ("v1.2.3-rc.2", "1.2.3-rc.2", "1.2.3"),
        ("1.2.3-dev0", "1.2.3-dev0", "1.2.3"),
        ("1.2.3-nightly.20261228", "1.2.3-nightly.20261228", "1.2.3"),
    ],
)
def test_prerelease_semver_normalized_for_installer_and_msix(
    tmp_path: Path,
    raw_version: str,
    expected_display: str,
    expected_numeric: str,
) -> None:
    ps = _find_powershell()
    if ps is None:
        pytest.skip("PowerShell not available on host")

    identity = dict(SAMPLE_IDENTITY)
    identity["version"] = raw_version
    id_file = tmp_path / "app-identity.json"
    id_file.write_text(json.dumps(identity), encoding="utf-8")
    out_dir = tmp_path / f"out-{expected_numeric}"

    res_iss = subprocess.run(
        [
            ps,
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(INSTALLER),
            "-IdentityPath",
            str(id_file),
            "-OutputDir",
            str(out_dir),
            "-EmitScriptOnly",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert res_iss.returncode == 0, res_iss.stderr
    iss_text = (out_dir / "setup.iss").read_text(encoding="utf-8-sig")
    assert f'#define Version "{expected_display}"' in iss_text
    assert f'#define NumericVersion "{expected_numeric}"' in iss_text
    assert "VersionInfoVersion={#NumericVersion}" in iss_text

    res_msix = subprocess.run(
        [
            ps,
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(MSIX),
            "-IdentityPath",
            str(id_file),
            "-OutputDir",
            str(out_dir),
            "-EmitManifestOnly",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert res_msix.returncode == 0, res_msix.stderr
    manifest_text = (out_dir / "AppxManifest.x64.xml").read_text(encoding="utf-8")
    assert f'Version="{expected_numeric}.0"' in manifest_text


def test_emit_inno_setup_with_replaces_installer_guids(tmp_path: Path) -> None:
    ps = _find_powershell()
    if ps is None:
        pytest.skip("PowerShell not available on host")

    identity = dict(SAMPLE_IDENTITY)
    identity["replacesInstallerGuids"] = ["{8D4F51D2-9072-4E2A-9D2B-411F5B789A1C}"]
    id_file = tmp_path / "app-identity.json"
    id_file.write_text(json.dumps(identity), encoding="utf-8")
    out_dir = tmp_path / "out-legacy"

    res_iss = subprocess.run(
        [
            ps,
            "-NoProfile",
            "-ExecutionPolicy",
            "Bypass",
            "-File",
            str(INSTALLER),
            "-IdentityPath",
            str(id_file),
            "-OutputDir",
            str(out_dir),
            "-EmitScriptOnly",
        ],
        capture_output=True,
        text=True,
        check=False,
    )
    assert res_iss.returncode == 0, res_iss.stderr
    iss_text = (out_dir / "setup.iss").read_text(encoding="utf-8-sig")
    assert "UninstallLegacyApp('{8D4F51D2-9072-4E2A-9D2B-411F5B789A1C}_is1')" in iss_text
    assert "ssPostInstall" in iss_text

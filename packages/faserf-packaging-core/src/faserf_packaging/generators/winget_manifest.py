"""Multi-file WingetCreate YAML manifest generator with strict field validation."""

from __future__ import annotations

import re
from pathlib import Path
from typing import Any

import yaml

from faserf_packaging.models import WingetInstallerEntry, WingetManifestBundle

_HEX64_RE = re.compile(r"^[0-9A-Fa-f]{64}$")
_VALID_ARCHES = {"x86", "x64", "arm", "arm64", "neutral"}
_VALID_SCOPES = {"user", "machine"}
_VALID_TYPES = {
    "msix",
    "msi",
    "appx",
    "exe",
    "zip",
    "inno",
    "nullsoft",
    "wix",
    "burn",
    "pwa",
    "portable",
}


def _validate_inputs(
    package_identifier: str,
    package_version: str,
    publisher: str,
    package_name: str,
    short_description: str,
    license_name: str,
    installers: list[WingetInstallerEntry],
) -> None:
    if not package_identifier or "." not in package_identifier:
        raise ValueError("PackageIdentifier must be in 'Publisher.Package' format")
    if not package_version or not package_version.strip():
        raise ValueError("PackageVersion is required")
    if not publisher or not publisher.strip():
        raise ValueError("Publisher is required")
    if not package_name or not package_name.strip():
        raise ValueError("PackageName is required")
    if not short_description or not short_description.strip():
        raise ValueError("ShortDescription is required")
    if not license_name or not license_name.strip():
        raise ValueError("License is required")
    if not installers:
        raise ValueError("At least one WingetInstallerEntry is required")

    for idx, inst in enumerate(installers):
        if inst.architecture not in _VALID_ARCHES:
            raise ValueError(
                f"Installer[{idx}] invalid Architecture '{inst.architecture}'; "
                f"expected one of {sorted(_VALID_ARCHES)}"
            )
        if inst.installer_type.lower() not in _VALID_TYPES:
            raise ValueError(
                f"Installer[{idx}] invalid InstallerType '{inst.installer_type}'; "
                f"expected one of {sorted(_VALID_TYPES)}"
            )
        if not inst.installer_url.startswith(("https://", "http://")):
            raise ValueError(f"Installer[{idx}] InstallerUrl must start with https:// or http://")
        if not _HEX64_RE.match(inst.installer_sha256):
            raise ValueError(f"Installer[{idx}] InstallerSha256 must be a 64-character hex digest")
        if inst.scope and inst.scope.lower() not in _VALID_SCOPES:
            raise ValueError(
                f"Installer[{idx}] invalid Scope '{inst.scope}'; expected 'user' or 'machine'"
            )


def _dump_yaml(data: dict[str, Any]) -> str:
    return yaml.safe_dump(
        data,
        sort_keys=False,
        default_flow_style=False,
        allow_unicode=True,
    )


def generate_winget_manifests(
    *,
    package_identifier: str,
    package_version: str,
    publisher: str,
    package_name: str,
    short_description: str,
    license_name: str,
    installers: list[WingetInstallerEntry],
    default_locale: str = "en-US",
    manifest_version: str = "1.6.0",
    publisher_url: str | None = None,
    package_url: str | None = None,
    license_url: str | None = None,
    description: str | None = None,
    tags: list[str] | None = None,
    output_base_dir: str | Path | None = None,
) -> WingetManifestBundle:
    """Generate validated multi-file Winget YAML manifests.

    Produces:
      - ``<id>.yaml`` (version manifest)
      - ``<id>.locale.<locale>.yaml`` (defaultLocale manifest)
      - ``<id>.installer.yaml`` (installer manifest)
    """
    _validate_inputs(
        package_identifier=package_identifier,
        package_version=package_version,
        publisher=publisher,
        package_name=package_name,
        short_description=short_description,
        license_name=license_name,
        installers=installers,
    )

    version_data: dict[str, Any] = {
        "PackageIdentifier": package_identifier,
        "PackageVersion": package_version,
        "DefaultLocale": default_locale,
        "ManifestType": "version",
        "ManifestVersion": manifest_version,
    }

    locale_data: dict[str, Any] = {
        "PackageIdentifier": package_identifier,
        "PackageVersion": package_version,
        "PackageLocale": default_locale,
        "Publisher": publisher,
        "Author": publisher,
        "PackageName": package_name,
        "License": license_name,
        "ShortDescription": short_description,
        "Description": description or short_description,
        "ManifestType": "defaultLocale",
        "ManifestVersion": manifest_version,
    }
    if publisher_url:
        locale_data["PublisherUrl"] = publisher_url
    if package_url:
        locale_data["PackageUrl"] = package_url
    if license_url:
        locale_data["LicenseUrl"] = license_url
    if tags:
        locale_data["Tags"] = list(tags)

    installer_data: dict[str, Any] = {
        "PackageIdentifier": package_identifier,
        "PackageVersion": package_version,
        "InstallerLocale": default_locale,
        "MinimumOSVersion": "10.0.0.0",
        "Platform": ["Windows.Desktop"],
        "Installers": [entry.to_manifest_dict() for entry in installers],
        "ManifestType": "installer",
        "ManifestVersion": manifest_version,
    }

    version_file = f"{package_identifier}.yaml"
    locale_file = f"{package_identifier}.locale.{default_locale}.yaml"
    installer_file = f"{package_identifier}.installer.yaml"

    files = {
        version_file: _dump_yaml(version_data),
        locale_file: _dump_yaml(locale_data),
        installer_file: _dump_yaml(installer_data),
    }

    written_dir: str | None = None
    if output_base_dir is not None:
        parts = package_identifier.split(".")
        first_char = parts[0][0].lower()
        manifest_dir = Path(output_base_dir) / "manifests" / first_char / Path(*parts) / package_version
        manifest_dir.mkdir(parents=True, exist_ok=True)
        for filename, content in files.items():
            (manifest_dir / filename).write_text(content, encoding="utf-8")
        written_dir = str(manifest_dir)

    return WingetManifestBundle(
        package_identifier=package_identifier,
        package_version=package_version,
        default_locale=default_locale,
        files=files,
        output_dir=written_dir,
    )

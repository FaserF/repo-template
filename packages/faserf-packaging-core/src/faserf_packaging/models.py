"""Typed data models shared across faserf-packaging-core."""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any


@dataclass
class InstallerAnalysis:
    """Normalized analysis result for Windows and macOS installer files."""

    file_path: str
    installer_type: str = "Unknown"
    product_name: str | None = None
    product_version: str | None = None
    manufacturer: str | None = None
    product_code: str | None = None
    upgrade_code: str | None = None
    install_path: str | None = None
    install_switches: list[str] = field(default_factory=list)
    uninstall_switches: list[str] = field(default_factory=list)
    detection_hints: list[str] = field(default_factory=list)
    properties: dict[str, str] = field(default_factory=dict)
    sha256: str | None = None
    is_signed: bool | None = None
    confidence: float = 0.0
    website: str | None = None

    # macOS metadata fields
    bundle_id: str | None = None
    min_os_version: str | None = None
    package_ids: list[str] = field(default_factory=list)

    # Validation status
    is_corrupted: bool = False
    corruption_reason: str | None = None
    silent_disabled_reason: str | None = None
    switch_explanations: list[dict[str, str]] = field(default_factory=list)

    def to_dict(self) -> dict[str, Any]:
        return {
            "file_path": self.file_path,
            "installer_type": self.installer_type,
            "product_name": self.product_name,
            "product_version": self.product_version,
            "manufacturer": self.manufacturer,
            "product_code": self.product_code,
            "upgrade_code": self.upgrade_code,
            "install_path": self.install_path,
            "install_switches": list(self.install_switches),
            "uninstall_switches": list(self.uninstall_switches),
            "detection_hints": list(self.detection_hints),
            "properties": dict(self.properties),
            "sha256": self.sha256,
            "is_signed": self.is_signed,
            "confidence": self.confidence,
            "website": self.website,
            "bundle_id": self.bundle_id,
            "min_os_version": self.min_os_version,
            "package_ids": list(self.package_ids),
            "is_corrupted": self.is_corrupted,
            "corruption_reason": self.corruption_reason,
            "silent_disabled_reason": self.silent_disabled_reason,
            "switch_explanations": list(self.switch_explanations),
        }


@dataclass
class MsiMetadata:
    """Extracted metadata from a Windows Installer (.msi) OLE2/CFB database."""

    file_path: str
    product_code: str | None = None
    upgrade_code: str | None = None
    product_name: str | None = None
    product_version: str | None = None
    manufacturer: str | None = None
    product_language: str | None = None
    properties: dict[str, str] = field(default_factory=dict)
    source: str = "cfb"  # "cfb", "ole_summary", or "none"
    confidence: float = 0.0

    def to_analysis(self) -> InstallerAnalysis:
        uninstall_switches = (
            ["msiexec.exe", "/x", self.product_code, "/qn", "/norestart"]
            if self.product_code
            else ["/x", self.file_path, "/qn", "/norestart"]
        )
        hints: list[str] = []
        if self.product_code:
            hints.append(f"msi:{self.product_code}")
        if self.upgrade_code:
            hints.append(f"upgrade:{self.upgrade_code}")
        return InstallerAnalysis(
            file_path=self.file_path,
            installer_type="MSI Database",
            product_name=self.product_name,
            product_version=self.product_version,
            manufacturer=self.manufacturer,
            product_code=self.product_code,
            upgrade_code=self.upgrade_code,
            install_switches=["/qn", "/norestart"],
            uninstall_switches=uninstall_switches,
            detection_hints=hints,
            properties=dict(self.properties),
            confidence=self.confidence,
        )


@dataclass
class MsixMetadata:
    """Extracted metadata from an MSIX/AppX package archive."""

    file_path: str
    identity_name: str | None = None
    publisher: str | None = None
    version: str | None = None
    architecture: str | None = None
    display_name: str | None = None
    publisher_display_name: str | None = None
    description: str | None = None
    properties: dict[str, str] = field(default_factory=dict)
    capabilities: list[str] = field(default_factory=list)
    applications: list[dict[str, str]] = field(default_factory=list)
    confidence: float = 0.0

    def to_analysis(self) -> InstallerAnalysis:
        hints: list[str] = []
        if self.identity_name:
            hints.append(f"msix:{self.identity_name}")
        return InstallerAnalysis(
            file_path=self.file_path,
            installer_type="MSIX Package",
            product_name=self.display_name or self.identity_name,
            product_version=self.version,
            manufacturer=self.publisher_display_name or self.publisher,
            detection_hints=hints,
            properties=dict(self.properties),
            confidence=self.confidence,
        )


@dataclass
class MacOsMetadata:
    """Extracted metadata from macOS .pkg, .dmg, .app, or .ipa artifacts."""

    file_path: str
    package_kind: str = "unknown"  # "pkg", "dmg", "app", "ipa", "zip"
    bundle_id: str | None = None
    product_name: str | None = None
    product_version: str | None = None
    min_os_version: str | None = None
    package_ids: list[str] = field(default_factory=list)
    properties: dict[str, str] = field(default_factory=dict)
    confidence: float = 0.0

    def to_analysis(self) -> InstallerAnalysis:
        type_map = {
            "pkg": "MacOS PKG",
            "dmg": "MacOS DMG",
            "app": "MacOS App Bundle",
            "ipa": "MacOS IPA",
            "zip": "MacOS App Archive",
        }
        hints = [f"bundle:{self.bundle_id}"] if self.bundle_id else []
        return InstallerAnalysis(
            file_path=self.file_path,
            installer_type=type_map.get(self.package_kind, "MacOS Package"),
            product_name=self.product_name,
            product_version=self.product_version,
            bundle_id=self.bundle_id,
            min_os_version=self.min_os_version,
            package_ids=list(self.package_ids),
            detection_hints=hints,
            properties=dict(self.properties),
            confidence=self.confidence,
        )


@dataclass
class ArchiveInspection:
    """Result of inspecting an archive or wrapper for nested installer payloads."""

    archive_path: str
    archive_format: str
    entries: list[str] = field(default_factory=list)
    installer_entries: list[str] = field(default_factory=list)
    wrapper_type: str | None = None
    silent_disabled_reason: str | None = None
    depth: int = 0
    nested_findings: list[InstallerAnalysis] = field(default_factory=list)


@dataclass
class IntuneWinPackageResult:
    """Result returned after building a Microsoft Intune .intunewin archive."""

    output_path: str
    setup_file: str
    package_name: str
    unencrypted_content_size: int
    encrypted_size: int
    encryption_key_b64: str
    mac_key_b64: str
    iv_b64: str
    mac_b64: str
    file_digest_b64: str
    file_digest_algorithm: str = "SHA256"
    profile_identifier: str = "ProfileVersion1"
    detection_xml: str = ""

    def to_graph_encryption_info(self) -> dict[str, str]:
        """Return camelCase fileEncryptionInfo payload for Microsoft Graph."""
        return {
            "@odata.type": "#microsoft.graph.fileEncryptionInfo",
            "encryptionKey": self.encryption_key_b64,
            "macKey": self.mac_key_b64,
            "initializationVector": self.iv_b64,
            "mac": self.mac_b64,
            "profileIdentifier": self.profile_identifier,
            "fileDigest": self.file_digest_b64,
            "fileDigestAlgorithm": self.file_digest_algorithm,
        }


@dataclass
class SecurityFinding:
    """Single vulnerability or threat intelligence finding."""

    source: str  # "osv" or "virustotal"
    finding_id: str
    summary: str
    severity: str = "UNKNOWN"
    package: str | None = None
    version: str | None = None
    details_url: str | None = None


@dataclass
class SecurityReport:
    """Aggregated file hash, OSV vulnerability, and VirusTotal lookup report."""

    file_path: str | None = None
    sha256: str | None = None
    sha1: str | None = None
    md5: str | None = None
    findings: list[SecurityFinding] = field(default_factory=list)
    virustotal_checked: bool = False
    virustotal_skipped_reason: str | None = None
    virustotal_stats: dict[str, int] = field(default_factory=dict)
    osv_checked: bool = False
    errors: list[str] = field(default_factory=list)


@dataclass
class WingetPackage:
    """Normalized Winget package metadata from api.winget.run or winget-pkgs."""

    package_identifier: str
    name: str | None = None
    publisher: str | None = None
    latest_version: str | None = None
    description: str | None = None
    homepage: str | None = None
    license: str | None = None
    tags: list[str] = field(default_factory=list)
    source: str = "winget.run"
    installers: list[dict[str, Any]] = field(default_factory=list)
    raw: dict[str, Any] = field(default_factory=dict)


@dataclass
class WingetInstallerEntry:
    """Single installer entry inside a Winget installer manifest."""

    architecture: str
    installer_url: str
    installer_sha256: str
    installer_type: str
    scope: str | None = None
    installer_switches: dict[str, str] = field(default_factory=dict)
    product_code: str | None = None

    def to_manifest_dict(self) -> dict[str, Any]:
        entry: dict[str, Any] = {
            "Architecture": self.architecture,
            "InstallerType": self.installer_type,
            "InstallerUrl": self.installer_url,
            "InstallerSha256": self.installer_sha256.upper(),
        }
        if self.scope:
            entry["Scope"] = self.scope
        if self.installer_switches:
            entry["InstallerSwitches"] = dict(self.installer_switches)
        if self.product_code:
            entry["ProductCode"] = self.product_code
        return entry


@dataclass
class WingetManifestBundle:
    """Generated multi-file Winget manifest YAML contents and paths."""

    package_identifier: str
    package_version: str
    default_locale: str
    files: dict[str, str] = field(default_factory=dict)
    output_dir: str | None = None

"""Core models, enums, and exception hierarchy for faserf-morphe-core."""

from __future__ import annotations

from dataclasses import dataclass, field
from enum import StrEnum
from pathlib import Path
from typing import Any


class SecurityError(RuntimeError):
    """Base error raised when a security guardrail blocks an operation."""


class PublicRepoRefusedError(SecurityError):
    """Raised when publishing to a public, unverified, or forbidden GitHub repo."""


class PatchEngineKind(StrEnum):
    """Supported Android APK patcher CLI engines."""

    MORPHE = "morphe"
    REVANCED = "revanced"


@dataclass(frozen=True)
class PatchJobConfig:
    """Configuration for a single APK patching job."""

    app_name: str
    source: str
    cli_jar: Path
    patches_file: Path
    input_apk: Path
    output_apk: Path
    arch: str = "universal"
    version: str = ""
    fallback_versions: tuple[str, ...] = ()
    include_patches: tuple[str, ...] = ()
    exclude_patches: tuple[str, ...] = ()
    patch_options: tuple[tuple[str, str], ...] = ()
    force_flag: bool = False
    java_bin: str = "java"
    extra_args: tuple[str, ...] = ()


@dataclass(frozen=True)
class PatchResult:
    """Outcome of running a patching job (including any retries/fallbacks)."""

    success: bool
    engine: PatchEngineKind
    output_apk: Path | None
    resolved_version: str
    stdout: str = ""
    stderr: str = ""
    return_code: int = 0
    attempts: int = 1
    failure_reason: str | None = None
    forced_build_suffix: bool = False


@dataclass
class BuildManifestEntry:
    """Persisted metadata record for one built (app, source, arch) artifact."""

    key: str
    app_name: str
    source: str
    arch: str = "universal"
    apk: str = ""
    built_version: str = ""
    config_version: str = ""
    source_sig: str = ""
    package_name: str = ""
    version_code: int = 0
    sha256: str = ""
    size: int = 0
    download_url: str = ""
    icon_url: str = ""
    version_agnostic: bool = False
    version_mode: str = ""
    added_ms: int = 0

    def to_dict(self) -> dict[str, Any]:
        """Serialize entry into a JSON-compatible dictionary."""
        return {
            "key": self.key,
            "app_name": self.app_name,
            "source": self.source,
            "arch": self.arch,
            "apk": self.apk,
            "built_version": self.built_version,
            "config_version": self.config_version,
            "source_sig": self.source_sig,
            "package_name": self.package_name,
            "version_code": self.version_code,
            "sha256": self.sha256,
            "size": self.size,
            "download_url": self.download_url,
            "icon_url": self.icon_url,
            "version_agnostic": self.version_agnostic,
            "version_mode": self.version_mode,
            "added_ms": self.added_ms,
        }

    @classmethod
    def from_dict(cls, data: dict[str, Any], *, key_override: str = "") -> BuildManifestEntry:
        """Deserialize a manifest dictionary into a BuildManifestEntry."""
        app_name = str(data.get("app_name", "") or "")
        source = str(data.get("source", "") or "")
        arch = str(data.get("arch", "universal") or "universal")
        key = key_override or str(data.get("key") or f"{app_name}|{source}|{arch}")
        return cls(
            key=key,
            app_name=app_name,
            source=source,
            arch=arch,
            apk=str(data.get("apk", "") or ""),
            built_version=str(data.get("built_version", "") or ""),
            config_version=str(data.get("config_version", "") or ""),
            source_sig=str(data.get("source_sig", "") or ""),
            package_name=str(data.get("package_name", "") or ""),
            version_code=int(data.get("version_code") or 0),
            sha256=str(data.get("sha256", "") or ""),
            size=int(data.get("size") or 0),
            download_url=str(data.get("download_url", "") or ""),
            icon_url=str(data.get("icon_url", "") or ""),
            version_agnostic=bool(data.get("version_agnostic", False)),
            version_mode=str(data.get("version_mode", "") or ""),
            added_ms=int(data.get("added_ms") or 0),
        )


@dataclass(frozen=True)
class ReleaseArtifact:
    """Built artifact ready for publishing or fleet deployment."""

    path: Path
    name: str
    sha256: str = ""
    size: int = 0
    content_type: str = "application/vnd.android.package-archive"
    url: str = ""
    app_name: str = ""
    source: str = ""
    arch: str = "universal"
    version: str = ""
    package_name: str = ""
    version_code: int = 0


@dataclass(frozen=True)
class DeployTarget:
    """Generic fleet deployment target configuration (zero hardcoded endpoints)."""

    name: str
    transport: str
    endpoint: str
    token: str = ""
    device_id: str = ""
    topic: str = ""
    timeout_seconds: int = 120
    enabled: bool = True
    headers: dict[str, str] = field(default_factory=dict)

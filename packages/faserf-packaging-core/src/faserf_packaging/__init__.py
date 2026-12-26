"""Shared pure-Python packaging core library."""

from faserf_packaging.models import (
    ArchiveInspection,
    InstallerAnalysis,
    IntuneWinPackageResult,
    MacOsMetadata,
    MsiMetadata,
    MsixMetadata,
    SecurityFinding,
    SecurityReport,
    WingetInstallerEntry,
    WingetManifestBundle,
    WingetPackage,
)

__version__ = "11.1.0"

__all__ = [
    "__version__",
    "ArchiveInspection",
    "InstallerAnalysis",
    "IntuneWinPackageResult",
    "MacOsMetadata",
    "MsiMetadata",
    "MsixMetadata",
    "SecurityFinding",
    "SecurityReport",
    "WingetInstallerEntry",
    "WingetManifestBundle",
    "WingetPackage",
]

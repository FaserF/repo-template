"""Installer and archive analyzers."""

from faserf_packaging.analyzers.archive_inspector import (
    ArchiveInspector,
    check_file_integrity,
)
from faserf_packaging.analyzers.exe_analyzer import ExeAnalyzer
from faserf_packaging.analyzers.macos_analyzer import MacOsAnalyzer
from faserf_packaging.analyzers.msi_analyzer import MsiAnalyzer
from faserf_packaging.analyzers.msix_analyzer import MsixAnalyzer
from faserf_packaging.analyzers.switch_explainer import explain_switches

__all__ = [
    "ArchiveInspector",
    "ExeAnalyzer",
    "MacOsAnalyzer",
    "MsiAnalyzer",
    "MsixAnalyzer",
    "check_file_integrity",
    "explain_switches",
]

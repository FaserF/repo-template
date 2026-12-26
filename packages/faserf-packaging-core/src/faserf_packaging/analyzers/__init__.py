"""Installer and archive analyzers."""

from faserf_packaging.analyzers.archive_inspector import ArchiveInspector
from faserf_packaging.analyzers.exe_analyzer import ExeAnalyzer
from faserf_packaging.analyzers.macos_analyzer import MacOsAnalyzer
from faserf_packaging.analyzers.msi_analyzer import MsiAnalyzer
from faserf_packaging.analyzers.msix_analyzer import MsixAnalyzer

__all__ = [
    "ArchiveInspector",
    "ExeAnalyzer",
    "MacOsAnalyzer",
    "MsiAnalyzer",
    "MsixAnalyzer",
]

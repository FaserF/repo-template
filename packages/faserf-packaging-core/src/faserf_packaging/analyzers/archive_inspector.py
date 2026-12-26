"""Nested archive inspector, wrapper detection, and silent-flag heuristics."""

from __future__ import annotations

import logging
import re
import tempfile
import zipfile
from pathlib import Path

from faserf_packaging.analyzers.exe_analyzer import ExeAnalyzer
from faserf_packaging.analyzers.msi_analyzer import MsiAnalyzer
from faserf_packaging.analyzers.msix_analyzer import MsixAnalyzer
from faserf_packaging.models import ArchiveInspection, InstallerAnalysis

logger = logging.getLogger(__name__)

try:
    import py7zr  # type: ignore[import-untyped]
except ImportError:
    py7zr = None

_INSTALLER_SUFFIXES = {".exe", ".msi", ".msix", ".appx", ".pkg", ".dmg"}
_ARCHIVE_SUFFIXES = {".zip", ".7z"}
_SILENT_DISABLED_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("Silent install explicitly disabled", re.compile(r"silent\s+(?:mode\s+)?(?:is\s+)?disabled", re.I)),
    ("Interactive UI required", re.compile(r"(?:cannot|unable to)\s+run\s+(?:in\s+)?silent", re.I)),
    ("Switch not supported", re.compile(r"unknown\s+option|unrecognized\s+(?:option|switch)", re.I)),
)
_WRAPPER_MARKERS: tuple[tuple[str, bytes], ...] = (
    ("WiX Burn Bundle", b".wixburn"),
    ("NSIS SFX", b"NullsoftInst"),
    ("7-Zip SFX", b"7z\xbc\xaf\x27\x1c"),
    ("InstallShield Wrapper", b"InstallShield"),
    ("Inno Setup", b"Inno Setup"),
)


def _safe_extract_zip(zf: zipfile.ZipFile, dest: Path, max_members: int = 200) -> list[Path]:
    extracted: list[Path] = []
    dest_resolved = dest.resolve()
    for info in zf.infolist()[:max_members]:
        if info.is_dir():
            continue
        target = (dest_resolved / info.filename).resolve()
        if not target.is_relative_to(dest_resolved):
            continue
        target.parent.mkdir(parents=True, exist_ok=True)
        with zf.open(info, "r") as src, target.open("wb") as out:
            out.write(src.read())
        extracted.append(target)
    return extracted


class ArchiveInspector:
    """Inspect ZIP/7z archives for nested installers and detect wrapper hints."""

    def __init__(self) -> None:
        self._exe = ExeAnalyzer()
        self._msi = MsiAnalyzer()
        self._msix = MsixAnalyzer()

    def check_wrapper(self, file_path: Path) -> str | None:
        path = Path(file_path)
        if not path.is_file():
            return None
        with path.open("rb") as fh:
            data = fh.read(512 * 1024)
        for wrapper_name, marker in _WRAPPER_MARKERS:
            if marker in data:
                return wrapper_name
        return None

    def detect_silent_disabled(self, help_output: str) -> str | None:
        if not help_output:
            return None
        for reason, pattern in _SILENT_DISABLED_PATTERNS:
            if pattern.search(help_output):
                return reason
        return None

    def analyze_help_text(self, text: str) -> tuple[str | None, list[str]]:
        if not text:
            return None, []
        lowered = text.lower()
        switches: list[str] = []
        for token in ("/verysilent", "/suppressmsgboxes", "/norestart", "/quiet", "/qn", "/silent", "/s"):
            if token in lowered and token not in [s.lower() for s in switches]:
                switches.append(token.upper() if token in {"/verysilent", "/suppressmsgboxes", "/s"} else token)
        if "inno setup" in lowered:
            return "Inno Setup", switches
        if "msiexec" in lowered or "windows installer" in lowered:
            return "MSI Database", switches
        if "nullsoft" in lowered or "nsis" in lowered:
            return "NSIS", switches
        return None, switches

    def inspect(
        self,
        archive_path: Path,
        depth: int = 1,
        max_depth: int = 2,
    ) -> ArchiveInspection:
        path = Path(archive_path)
        suffix = path.suffix.lower()
        if suffix == ".zip" or zipfile.is_zipfile(path):
            return self._inspect_zip(path, depth=depth, max_depth=max_depth)
        if suffix == ".7z":
            return self._inspect_7z(path, depth=depth, max_depth=max_depth)
        return ArchiveInspection(
            archive_path=str(path),
            archive_format="unknown",
            wrapper_type=self.check_wrapper(path),
            depth=depth,
        )

    def _inspect_zip(self, path: Path, depth: int, max_depth: int) -> ArchiveInspection:
        inspection = ArchiveInspection(
            archive_path=str(path),
            archive_format="zip",
            depth=depth,
        )
        with zipfile.ZipFile(path, "r") as zf:
            entries = zf.namelist()
            inspection.entries = entries
            inspection.installer_entries = [
                n for n in entries if Path(n).suffix.lower() in _INSTALLER_SUFFIXES
            ]
            if depth > max_depth:
                return inspection
            with tempfile.TemporaryDirectory() as tmp:
                extracted = _safe_extract_zip(zf, Path(tmp))
                self._analyze_extracted(extracted, inspection, depth, max_depth)
        return inspection

    def _inspect_7z(self, path: Path, depth: int, max_depth: int) -> ArchiveInspection:
        inspection = ArchiveInspection(
            archive_path=str(path),
            archive_format="7z",
            depth=depth,
        )
        if py7zr is None:
            inspection.silent_disabled_reason = "py7zr not installed; 7z inspection skipped"
            return inspection
        try:
            with py7zr.SevenZipFile(path, mode="r") as sz:
                entries = sz.getnames()
                inspection.entries = entries
                inspection.installer_entries = [
                    n for n in entries if Path(n).suffix.lower() in _INSTALLER_SUFFIXES
                ]
                if depth > max_depth:
                    return inspection
                with tempfile.TemporaryDirectory() as tmp:
                    sz.extractall(path=tmp)
                    extracted = [p for p in Path(tmp).rglob("*") if p.is_file()]
                    self._analyze_extracted(extracted, inspection, depth, max_depth)
        except Exception as exc:
            logger.warning("Failed to inspect 7z archive %s: %s", path, exc)
        return inspection

    def _analyze_extracted(
        self,
        files: list[Path],
        inspection: ArchiveInspection,
        depth: int,
        max_depth: int,
    ) -> None:
        for item in files:
            suffix = item.suffix.lower()
            if suffix == ".msi":
                inspection.nested_findings.append(self._msi.analyze(item).to_analysis())
            elif suffix in {".msix", ".appx"}:
                inspection.nested_findings.append(self._msix.analyze(item).to_analysis())
            elif suffix == ".exe":
                analysis: InstallerAnalysis = self._exe.analyze(item)
                inspection.nested_findings.append(analysis)
            elif suffix in _ARCHIVE_SUFFIXES and depth < max_depth:
                nested = self.inspect(item, depth=depth + 1, max_depth=max_depth)
                inspection.nested_findings.extend(nested.nested_findings)

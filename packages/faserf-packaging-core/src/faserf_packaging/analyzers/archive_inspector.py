# SPDX-License-Identifier: MIT
"""Nested archive inspector, SFX EXE extractor, integrity check, and silent-flag heuristics."""

from __future__ import annotations

import logging
import re
import shutil
import subprocess
import tempfile
import zipfile
from pathlib import Path
from typing import Any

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
_OLE2_MAGIC = b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1"
_SEVENZ_MAGIC = b"7z\xbc\xaf\x27\x1c"
_ZIP_MAGIC = b"PK\x03\x04"
_XAR_MAGIC = b"xar!"

_SILENT_DISABLED_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    ("Silent install explicitly disabled", re.compile(r"silent\s+(?:mode\s+)?(?:is\s+)?disabled", re.I)),
    ("Silent mode disabled flag", re.compile(r"SilentModeDisabled|RequireGUI", re.I)),
    ("Interactive UI required", re.compile(r"(?:cannot|unable to)\s+run\s+(?:in\s+)?silent", re.I)),
    ("Switch not supported", re.compile(r"unknown\s+option|unrecognized\s+(?:option|switch)", re.I)),
)
_WRAPPER_MARKERS: tuple[tuple[str, bytes], ...] = (
    ("WiX Burn Bundle", b".wixburn"),
    ("NSIS SFX", b"NullsoftInst"),
    ("7-Zip SFX", _SEVENZ_MAGIC),
    ("InstallShield Wrapper", b"InstallShield"),
    ("Inno Setup", b"Inno Setup"),
)
_BURN_PKG_RE = re.compile(
    rb'<(MsiPackage|ExePackage)\b[^>]*?\b(?:Id|SourcePath|Name|CacheId)="([^"]+)"',
    re.I,
)
_BURN_ARGS_RE = re.compile(rb'\bInstallArguments="([^"]*)"', re.I)


def check_file_integrity(file_path: Path, expected_ext: str | None = None) -> dict[str, Any]:
    """Validate basic binary magic headers against expected installer extension."""
    path = Path(file_path)
    if not path.is_file():
        return {"is_corrupted": True, "corruption_reason": "File does not exist"}
    size = path.stat().st_size
    if size == 0:
        return {"is_corrupted": True, "corruption_reason": "File is empty (0 bytes)"}
    ext = (expected_ext or path.suffix).lower()
    with path.open("rb") as fh:
        head = fh.read(512)
        tail = b""
        if ext == ".dmg" and size >= 512:
            fh.seek(max(0, size - 512))
            tail = fh.read(512)

    lower_head = head.lstrip().lower()
    if lower_head.startswith((b"<!doctype html", b"<html", b"<?xml")) and ext in {
        ".exe", ".msi", ".msix", ".zip", ".7z", ".pkg", ".dmg"
    }:
        return {"is_corrupted": True, "corruption_reason": "File contains HTML/XML error page instead of binary"}
    if ext == ".exe" and not head.startswith(b"MZ"):
        return {"is_corrupted": True, "corruption_reason": "Missing MZ PE executable header"}
    if ext == ".msi" and not head.startswith(_OLE2_MAGIC):
        return {"is_corrupted": True, "corruption_reason": "Missing OLE2 CFB MSI header"}
    if ext in {".zip", ".msix", ".appx", ".msixbundle", ".appxbundle", ".intunewin"} and not head.startswith(_ZIP_MAGIC):
        return {"is_corrupted": True, "corruption_reason": "Missing ZIP container header"}
    if ext == ".7z" and not head.startswith(_SEVENZ_MAGIC):
        return {"is_corrupted": True, "corruption_reason": "Missing 7-Zip signature"}
    if ext == ".pkg" and not head.startswith(_XAR_MAGIC):
        return {"is_corrupted": True, "corruption_reason": "Missing macOS xar PKG header"}
    if ext == ".dmg" and size >= 512 and b"koly" not in tail and b"koly" not in head:
        return {"is_corrupted": False, "corruption_reason": None}
    return {"is_corrupted": False, "corruption_reason": None}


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


def _extract_with_7z_cli(archive_path: Path, dest: Path) -> list[Path]:
    seven_z = shutil.which("7z") or shutil.which("7za")
    if not seven_z:
        return []
    try:
        proc = subprocess.run(
            [seven_z, "x", "-y", f"-o{dest}", str(archive_path)],
            capture_output=True,
            timeout=30,
            check=False,
        )
        if proc.returncode != 0:
            return []
        return [p for p in dest.rglob("*") if p.is_file()][:200]
    except (OSError, subprocess.SubprocessError) as exc:
        logger.debug("7z CLI extraction failed for %s: %s", archive_path, exc)
        return []


def _scan_wix_burn_xml(data: bytes) -> tuple[list[str], list[InstallerAnalysis]]:
    entries: list[str] = []
    findings: list[InstallerAnalysis] = []
    for match in _BURN_PKG_RE.finditer(data):
        kind = match.group(1).decode("ascii", errors="ignore")
        pkg_name = match.group(2).decode("utf-8", errors="replace")
        if pkg_name in entries:
            continue
        entries.append(pkg_name)
        args_match = _BURN_ARGS_RE.search(data[match.start() : match.start() + 512])
        switches = (
            args_match.group(1).decode("utf-8", errors="replace").split()
            if args_match
            else (["/qn", "/norestart"] if kind.lower() == "msipackage" else ["/quiet"])
        )
        findings.append(
            InstallerAnalysis(
                file_path=pkg_name,
                installer_type="MSI Database" if kind.lower() == "msipackage" else "Nested EXE",
                product_name=Path(pkg_name).stem,
                install_switches=switches,
                confidence=0.75,
            )
        )
    return entries, findings


class ArchiveInspector:
    """Inspect ZIP/7z archives and SFX EXE wrappers for nested installers."""

    def __init__(self) -> None:
        self._exe = ExeAnalyzer()
        self._msi = MsiAnalyzer()
        self._msix = MsixAnalyzer()

    def check_wrapper(self, file_path: Path) -> str | None:
        path = Path(file_path)
        if not path.is_file():
            return None
        with path.open("rb") as fh:
            data = fh.read(2 * 1024 * 1024)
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

    def inspect(self, archive_path: Path, depth: int = 1, max_depth: int = 2) -> ArchiveInspection:
        path = Path(archive_path)
        suffix = path.suffix.lower()
        if suffix == ".zip" or (suffix != ".exe" and zipfile.is_zipfile(path)):
            return self._inspect_zip(path, depth=depth, max_depth=max_depth)
        if suffix == ".7z":
            return self._inspect_7z(path, depth=depth, max_depth=max_depth)
        if suffix == ".exe":
            return self._inspect_exe_wrapper(path, depth=depth, max_depth=max_depth)
        return ArchiveInspection(
            archive_path=str(path),
            archive_format="unknown",
            wrapper_type=self.check_wrapper(path),
            depth=depth,
        )

    def _inspect_exe_wrapper(self, path: Path, depth: int, max_depth: int) -> ArchiveInspection:
        wrapper = self.check_wrapper(path)
        inspection = ArchiveInspection(
            archive_path=str(path),
            archive_format="sfx_exe" if wrapper else "exe",
            wrapper_type=wrapper,
            depth=depth,
        )
        with path.open("rb") as fh:
            data = fh.read(4 * 1024 * 1024)
        silent_hit = self.detect_silent_disabled(data.decode("latin-1", errors="ignore"))
        if silent_hit:
            inspection.silent_disabled_reason = silent_hit
        if b"MsiPackage" in data or b"ExePackage" in data or b".wixburn" in data:
            entries, nested = _scan_wix_burn_xml(data)
            inspection.installer_entries.extend(entries)
            inspection.nested_findings.extend(nested)
        if depth <= max_depth and (
            _SEVENZ_MAGIC in data or b"InstallShield" in data or wrapper in {"7-Zip SFX", "NSIS SFX"}
        ):
            with tempfile.TemporaryDirectory(prefix="sc-sfx-") as tmp:
                extracted = _extract_with_7z_cli(path, Path(tmp))
                if not extracted and _SEVENZ_MAGIC in data and py7zr is not None:
                    offset = data.find(_SEVENZ_MAGIC)
                    if offset >= 0:
                        sliced = Path(tmp) / "embedded.7z"
                        with path.open("rb") as src, sliced.open("wb") as out:
                            src.seek(offset)
                            shutil.copyfileobj(src, out)
                        sub = self._inspect_7z(sliced, depth=depth + 1, max_depth=max_depth)
                        inspection.entries.extend(sub.entries)
                        inspection.installer_entries.extend(sub.installer_entries)
                        inspection.nested_findings.extend(sub.nested_findings)
                elif extracted:
                    inspection.entries = [p.name for p in extracted]
                    inspection.installer_entries = [
                        p.name for p in extracted if p.suffix.lower() in _INSTALLER_SUFFIXES
                    ]
                    self._analyze_extracted(extracted, inspection, depth, max_depth)
        return inspection

    def _inspect_zip(self, path: Path, depth: int, max_depth: int) -> ArchiveInspection:
        inspection = ArchiveInspection(archive_path=str(path), archive_format="zip", depth=depth)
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
        inspection = ArchiveInspection(archive_path=str(path), archive_format="7z", depth=depth)
        with tempfile.TemporaryDirectory() as tmp:
            extracted: list[Path] = []
            if py7zr is not None:
                try:
                    with py7zr.SevenZipFile(path, mode="r") as sz:
                        entries = sz.getnames()
                        inspection.entries = entries
                        inspection.installer_entries = [
                            n for n in entries if Path(n).suffix.lower() in _INSTALLER_SUFFIXES
                        ]
                        if depth > max_depth:
                            return inspection
                        sz.extractall(path=tmp)
                        extracted = [p for p in Path(tmp).rglob("*") if p.is_file()]
                except Exception as exc:
                    logger.warning("py7zr failed for %s: %s", path, exc)
            else:
                extracted = _extract_with_7z_cli(path, Path(tmp))
                if extracted:
                    inspection.entries = [p.name for p in extracted]
                    inspection.installer_entries = [
                        p.name for p in extracted if p.suffix.lower() in _INSTALLER_SUFFIXES
                    ]
                else:
                    inspection.silent_disabled_reason = "py7zr and 7z CLI not available; 7z inspection skipped"
                    return inspection
            self._analyze_extracted(extracted, inspection, depth, max_depth)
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
                inspection.nested_findings.append(self._exe.analyze(item))
            elif suffix in _ARCHIVE_SUFFIXES and depth < max_depth:
                nested = self.inspect(item, depth=depth + 1, max_depth=max_depth)
                inspection.nested_findings.extend(nested.nested_findings)

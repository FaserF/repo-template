"""macOS .pkg, .dmg, .app, and .ipa metadata analyzer with pure-Python xar reader."""

from __future__ import annotations

import logging
import plistlib
import re
import shutil
import struct
import subprocess
import tempfile
import xml.etree.ElementTree as ET
import zipfile
import zlib
from pathlib import Path

from faserf_packaging.models import MacOsMetadata

logger = logging.getLogger(__name__)

_XAR_MAGIC = b"xar!"


def _safe_parse_xml(xml_bytes: bytes) -> ET.Element:
    if b"<!DOCTYPE" in xml_bytes.upper() or b"<!ENTITY" in xml_bytes.upper():
        raise ValueError("Refusing to parse XML containing DOCTYPE or ENTITY declarations")
    return ET.fromstring(xml_bytes)


def extract_xar_entries(file_path: Path, target_names: set[str]) -> dict[str, bytes]:
    """Read named files directly from a flat macOS .pkg (xar archive) in pure Python."""
    results: dict[str, bytes] = {}
    with file_path.open("rb") as fh:
        header = fh.read(28)
        if len(header) < 28 or header[:4] != _XAR_MAGIC:
            return results
        header_size, _version, toc_comp_len, _toc_uncomp_len, _cksum_alg = struct.unpack(
            ">HHQQI", header[4:28]
        )
        fh.seek(header_size)
        toc_compressed = fh.read(toc_comp_len)
        if len(toc_compressed) < toc_comp_len:
            return results
        toc_xml = zlib.decompress(toc_compressed)
        toc_root = _safe_parse_xml(toc_xml)
        heap_start = header_size + toc_comp_len

        for file_elem in toc_root.findall(".//file"):
            name_elem = file_elem.find("name")
            if name_elem is None or not name_elem.text:
                continue
            name = name_elem.text.strip()
            if name not in target_names:
                continue
            data_elem = file_elem.find("data")
            if data_elem is None:
                continue
            offset_elem = data_elem.find("offset")
            length_elem = data_elem.find("length")
            encoding_elem = data_elem.find("encoding")
            if offset_elem is None or length_elem is None:
                continue
            offset = int(offset_elem.text or "0")
            length = int(length_elem.text or "0")
            fh.seek(heap_start + offset)
            raw = fh.read(length)
            style = encoding_elem.get("style", "") if encoding_elem is not None else ""
            if style == "application/x-gzip":
                raw = zlib.decompress(raw, wbits=16 + zlib.MAX_WBITS)
            elif style == "application/octet-stream" or not style:
                logger.debug("XAR entry %s stored uncompressed", name)
            elif style == "application/x-zlib":
                raw = zlib.decompress(raw)
            results[name] = raw

    return results


class MacOsAnalyzer:
    """Analyze macOS installers (.pkg, .dmg, .app, .ipa, or zipped .app)."""

    def can_analyze(self, file_path: Path) -> bool:
        path = Path(file_path)
        if not path.exists():
            return False
        if path.suffix.lower() in {".pkg", ".dmg", ".app", ".ipa"}:
            return True
        if path.is_file() and zipfile.is_zipfile(path):
            try:
                with zipfile.ZipFile(path, "r") as zf:
                    return any(
                        n.endswith(".app/") or n.endswith("Info.plist")
                        for n in zf.namelist()
                    )
            except Exception:
                return False
        return False

    def analyze(self, file_path: Path) -> MacOsMetadata:
        path = Path(file_path)
        suffix = path.suffix.lower()
        meta = MacOsMetadata(file_path=str(path))
        try:
            if suffix == ".pkg":
                meta.package_kind = "pkg"
                self._analyze_pkg(path, meta)
            elif suffix == ".dmg":
                meta.package_kind = "dmg"
                self._analyze_dmg(path, meta)
            elif suffix == ".app" and path.is_dir():
                meta.package_kind = "app"
                self._analyze_app_dir(path, meta)
            elif suffix == ".ipa" or zipfile.is_zipfile(path):
                meta.package_kind = "ipa" if suffix == ".ipa" else "zip"
                self._analyze_zip(path, meta)
        except Exception as exc:
            logger.warning("Failed to analyze macOS artifact %s: %s", path, exc)
            meta.properties["error"] = str(exc)
        return meta

    def _analyze_pkg(self, file_path: Path, meta: MacOsMetadata) -> None:
        entries = extract_xar_entries(file_path, {"Distribution", "PackageInfo"})
        if "Distribution" in entries:
            self._parse_distribution_xml(entries["Distribution"], meta)
        if "PackageInfo" in entries:
            self._parse_package_info_xml(entries["PackageInfo"], meta)
        if meta.bundle_id or meta.package_ids:
            meta.confidence = 1.0
        elif file_path.is_file():
            meta.confidence = 0.3

    @classmethod
    def _analyze_dmg(cls, file_path: Path, meta: MacOsMetadata) -> None:
        size = file_path.stat().st_size if file_path.is_file() else 0
        with file_path.open("rb") as fh:
            head = fh.read(512)
            tail = b""
            if size >= 512:
                fh.seek(size - 512)
                tail = fh.read(512)
        if b"koly" in tail or head.endswith(b"koly"):
            meta.properties["format"] = "udif"
        elif len(head) >= 512:
            meta.properties["format"] = "dmg"
        meta.product_name = meta.product_name or file_path.stem

        if cls._extract_dmg_plist_via_7z(file_path, meta):
            meta.confidence = 0.9 if meta.bundle_id else 0.7
            return
        if cls._scan_dmg_embedded_plist(file_path, meta):
            meta.confidence = 0.85 if meta.bundle_id else 0.65
            return
        meta.confidence = 0.35

    @classmethod
    def _extract_dmg_plist_via_7z(cls, file_path: Path, meta: MacOsMetadata) -> bool:
        seven_z = shutil.which("7z") or shutil.which("7za")
        if not seven_z:
            return False
        try:
            listing = subprocess.run(
                [seven_z, "l", "-slt", str(file_path)],
                capture_output=True,
                text=True,
                timeout=20,
                check=False,
            )
            if listing.returncode != 0:
                return False
            candidates = [
                line[7:].strip()
                for line in listing.stdout.splitlines()
                if line.startswith("Path = ") and line.strip().endswith("Contents/Info.plist")
            ]
            if not candidates:
                return False
            with tempfile.TemporaryDirectory(prefix="sc-dmg-") as tmp:
                res = subprocess.run(
                    [seven_z, "e", "-y", f"-o{tmp}", str(file_path), candidates[0]],
                    capture_output=True,
                    timeout=20,
                    check=False,
                )
                if res.returncode != 0:
                    return False
                extracted = Path(tmp) / "Info.plist"
                if not extracted.is_file():
                    return False
                data = plistlib.loads(extracted.read_bytes())
                if isinstance(data, dict):
                    cls._populate_from_plist(data, meta)
                    return bool(meta.bundle_id or meta.product_version)
        except (OSError, subprocess.SubprocessError, plistlib.InvalidFileException):
            return False
        return False

    @classmethod
    def _scan_dmg_embedded_plist(cls, file_path: Path, meta: MacOsMetadata) -> bool:
        plist_re = re.compile(rb"<plist\b[^>]*>.*?</plist>", re.S)
        try:
            with file_path.open("rb") as fh:
                chunk = fh.read(8 * 1024 * 1024)
        except OSError:
            return False
        for match in plist_re.finditer(chunk):
            raw = match.group(0)
            if b"CFBundleIdentifier" not in raw:
                continue
            try:
                data = plistlib.loads(raw)
            except Exception:
                continue
            if isinstance(data, dict) and data.get("CFBundleIdentifier"):
                cls._populate_from_plist(data, meta)
                return True
        return False

    def _analyze_app_dir(self, app_dir: Path, meta: MacOsMetadata) -> None:
        plist_path = app_dir / "Contents" / "Info.plist"
        if not plist_path.is_file():
            return
        with plist_path.open("rb") as fh:
            data = plistlib.load(fh)
        self._populate_from_plist(data, meta)
        meta.confidence = 1.0 if meta.bundle_id else 0.5

    def _analyze_zip(self, zip_path: Path, meta: MacOsMetadata) -> None:
        with zipfile.ZipFile(zip_path, "r") as zf:
            plist_names = [n for n in zf.namelist() if n.endswith("Info.plist")]
            for name in plist_names:
                try:
                    data = plistlib.loads(zf.read(name))
                except Exception:
                    continue
                if data.get("CFBundlePackageType") == "APPL" or meta.package_kind == "ipa":
                    self._populate_from_plist(data, meta)
                    meta.confidence = 1.0 if meta.bundle_id else 0.6
                    if meta.bundle_id:
                        return
                elif not meta.bundle_id:
                    self._populate_from_plist(data, meta)
                    meta.confidence = 0.7

    @staticmethod
    def _populate_from_plist(data: dict, meta: MacOsMetadata) -> None:
        meta.bundle_id = data.get("CFBundleIdentifier") or meta.bundle_id
        meta.product_version = (
            data.get("CFBundleShortVersionString")
            or data.get("CFBundleVersion")
            or meta.product_version
        )
        meta.product_name = (
            data.get("CFBundleName")
            or data.get("CFBundleDisplayName")
            or meta.product_name
        )
        meta.min_os_version = data.get("LSMinimumSystemVersion") or meta.min_os_version

    @staticmethod
    def _parse_distribution_xml(xml_bytes: bytes, meta: MacOsMetadata) -> None:
        root = _safe_parse_xml(xml_bytes)
        for pkg_ref in root.findall(".//pkg-ref"):
            pid = pkg_ref.get("id")
            if pid and pid not in meta.package_ids:
                meta.package_ids.append(pid)
                if not meta.bundle_id:
                    meta.bundle_id = pid
            ver = pkg_ref.get("version")
            if ver and not meta.product_version:
                meta.product_version = ver
        title = root.find(".//title")
        if title is not None and title.text:
            meta.product_name = title.text.strip()

    @staticmethod
    def _parse_package_info_xml(xml_bytes: bytes, meta: MacOsMetadata) -> None:
        root = _safe_parse_xml(xml_bytes)
        if root.tag != "pkg-info":
            return
        pid = root.get("identifier")
        ver = root.get("version")
        if pid:
            if not meta.bundle_id:
                meta.bundle_id = pid
            if pid not in meta.package_ids:
                meta.package_ids.append(pid)
        if ver and not meta.product_version:
            meta.product_version = ver

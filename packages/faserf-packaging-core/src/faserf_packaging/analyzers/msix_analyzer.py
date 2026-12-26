"""MSIX / AppX manifest analyzer."""

from __future__ import annotations

import logging
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

from faserf_packaging.models import MsixMetadata

logger = logging.getLogger(__name__)


def _local_tag(tag: str) -> str:
    if "}" in tag:
        return tag.split("}", 1)[1]
    return tag


def _safe_parse_xml(xml_bytes: bytes) -> ET.Element:
    if b"<!DOCTYPE" in xml_bytes.upper() or b"<!ENTITY" in xml_bytes.upper():
        raise ValueError("Refusing to parse XML containing DOCTYPE or ENTITY declarations")
    return ET.fromstring(xml_bytes)


class MsixAnalyzer:
    """Parse MSIX/AppX ZIP containers and extract AppxManifest.xml metadata."""

    SUPPORTED_SUFFIXES = {".msix", ".appx", ".msixbundle", ".appxbundle"}

    def can_analyze(self, file_path: Path) -> bool:
        path = Path(file_path)
        if not path.is_file():
            return False
        if path.suffix.lower() in self.SUPPORTED_SUFFIXES:
            return True
        if not zipfile.is_zipfile(path):
            return False
        try:
            with zipfile.ZipFile(path, "r") as zf:
                return any(
                    name.lower().endswith("appxmanifest.xml") for name in zf.namelist()
                )
        except Exception:
            return False

    def analyze(self, file_path: Path) -> MsixMetadata:
        path = Path(file_path)
        meta = MsixMetadata(file_path=str(path))
        try:
            with zipfile.ZipFile(path, "r") as zf:
                manifest_name = self._find_manifest(zf.namelist())
                if not manifest_name:
                    logger.warning("No AppxManifest.xml found in %s", path)
                    return meta
                root = _safe_parse_xml(zf.read(manifest_name))
                self._populate_from_manifest(root, meta)
                meta.confidence = 1.0 if meta.identity_name else 0.5
        except Exception as exc:
            logger.warning("Failed to parse MSIX %s: %s", path, exc)
        return meta

    @staticmethod
    def _find_manifest(names: list[str]) -> str | None:
        for name in names:
            if name.lower() == "appxmanifest.xml":
                return name
        for name in names:
            if name.lower().endswith("/appxmanifest.xml"):
                return name
        return None

    @staticmethod
    def _populate_from_manifest(root: ET.Element, meta: MsixMetadata) -> None:
        for elem in root.iter():
            tag = _local_tag(elem.tag)
            if tag == "Identity" and meta.identity_name is None:
                meta.identity_name = elem.get("Name")
                meta.publisher = elem.get("Publisher")
                meta.version = elem.get("Version")
                meta.architecture = elem.get("ProcessorArchitecture")
            elif tag == "Properties":
                for child in elem:
                    ctag = _local_tag(child.tag)
                    text = (child.text or "").strip()
                    if not text:
                        continue
                    meta.properties[ctag] = text
                    if ctag == "DisplayName":
                        meta.display_name = text
                    elif ctag == "PublisherDisplayName":
                        meta.publisher_display_name = text
                    elif ctag == "Description":
                        meta.description = text
            elif tag in {"Capability", "DeviceCapability"}:
                cap_name = elem.get("Name")
                if cap_name and cap_name not in meta.capabilities:
                    meta.capabilities.append(cap_name)
            elif tag == "Application":
                app_id = elem.get("Id")
                executable = elem.get("Executable")
                if app_id or executable:
                    meta.applications.append(
                        {"Id": app_id or "", "Executable": executable or ""}
                    )

"""Pure-Python Microsoft Intune .intunewin builder and round-trip verifier."""

from __future__ import annotations

import base64
import hashlib
import hmac
import io
import os
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

from cryptography.hazmat.primitives import padding
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

from faserf_packaging.models import IntuneWinPackageResult

_INNER_ENTRY = "IntuneWinPackage/Contents/IntunePackage.intunewin"
_DETECTION_ENTRY = "IntuneWinPackage/Metadata/Detection.xml"
_PROFILE_ID = "ProfileVersion1"


def _safe_parse_xml(xml_bytes: bytes) -> ET.Element:
    if b"<!DOCTYPE" in xml_bytes.upper() or b"<!ENTITY" in xml_bytes.upper():
        raise ValueError("Refusing to parse XML containing DOCTYPE or ENTITY declarations")
    return ET.fromstring(xml_bytes)


def _create_inner_zip(source_dir: Path) -> bytes:
    buffer = io.BytesIO()
    files = sorted(p for p in source_dir.rglob("*") if p.is_file())
    if not files:
        raise ValueError(f"Source directory contains no files: {source_dir}")
    with zipfile.ZipFile(buffer, mode="w", compression=zipfile.ZIP_DEFLATED) as zf:
        for file_path in files:
            arcname = file_path.relative_to(source_dir).as_posix()
            zf.write(file_path, arcname=arcname)
    return buffer.getvalue()


def _build_detection_xml(
    package_name: str,
    setup_file: str,
    unencrypted_size: int,
    enc_key_b64: str,
    mac_key_b64: str,
    iv_b64: str,
    mac_b64: str,
    file_digest_b64: str,
    msi_info: dict[str, str] | None = None,
) -> str:
    root = ET.Element(
        "ApplicationInfo",
        {
            "xmlns:xsd": "http://www.w3.org/2001/XMLSchema",
            "xmlns:xsi": "http://www.w3.org/2001/XMLSchema-instance",
            "ToolVersion": "1.8.6.0",
        },
    )
    ET.SubElement(root, "Name").text = package_name
    ET.SubElement(root, "UnencryptedContentSize").text = str(unencrypted_size)
    ET.SubElement(root, "FileName").text = "IntunePackage.intunewin"
    ET.SubElement(root, "SetupFile").text = setup_file

    enc = ET.SubElement(root, "EncryptionInfo")
    ET.SubElement(enc, "EncryptionKey").text = enc_key_b64
    ET.SubElement(enc, "MacKey").text = mac_key_b64
    ET.SubElement(enc, "InitializationVector").text = iv_b64
    ET.SubElement(enc, "Mac").text = mac_b64
    ET.SubElement(enc, "ProfileIdentifier").text = _PROFILE_ID
    ET.SubElement(enc, "FileDigest").text = file_digest_b64
    ET.SubElement(enc, "FileDigestAlgorithm").text = "SHA256"

    if msi_info:
        msi_el = ET.SubElement(root, "MsiInfo")
        for key, value in msi_info.items():
            ET.SubElement(msi_el, key).text = value

    ET.indent(root, space="  ")
    return ET.tostring(root, encoding="unicode", xml_declaration=True)


def build_intunewin(
    source_dir: str | Path,
    setup_file: str,
    output_dir: str | Path,
    *,
    package_name: str | None = None,
    output_filename: str | None = None,
    msi_info: dict[str, str] | None = None,
) -> IntuneWinPackageResult:
    """Build an encrypted ``.intunewin`` archive purely in Python.

    Layout inside outer ``.intunewin`` ZIP:
      - ``IntuneWinPackage/Contents/IntunePackage.intunewin``:
        ``[32-byte HMAC-SHA256][16-byte IV][AES-256-CBC(PKCS7(inner_zip))]``
      - ``IntuneWinPackage/Metadata/Detection.xml``
    """
    src_path = Path(source_dir)
    if not src_path.is_dir():
        raise FileNotFoundError(f"Source directory not found: {src_path}")

    setup_rel = Path(setup_file).name if not (src_path / setup_file).is_file() else setup_file
    if not (src_path / setup_rel).is_file():
        raise FileNotFoundError(f"Setup file '{setup_file}' not found inside {src_path}")

    out_dir = Path(output_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    stem = Path(setup_rel).stem
    pkg_name = package_name or Path(setup_rel).name
    out_name = output_filename or f"{stem}.intunewin"
    out_path = out_dir / out_name

    plaintext = _create_inner_zip(src_path)
    unencrypted_size = len(plaintext)
    file_digest = hashlib.sha256(plaintext).digest()

    enc_key = os.urandom(32)
    mac_key = os.urandom(32)
    iv = os.urandom(16)

    padder = padding.PKCS7(128).padder()
    padded = padder.update(plaintext) + padder.finalize()
    encryptor = Cipher(algorithms.AES(enc_key), modes.CBC(iv)).encryptor()
    ciphertext = encryptor.update(padded) + encryptor.finalize()

    iv_and_cipher = iv + ciphertext
    mac_digest = hmac.new(mac_key, iv_and_cipher, hashlib.sha256).digest()
    encrypted_blob = mac_digest + iv_and_cipher

    enc_key_b64 = base64.b64encode(enc_key).decode("ascii")
    mac_key_b64 = base64.b64encode(mac_key).decode("ascii")
    iv_b64 = base64.b64encode(iv).decode("ascii")
    mac_b64 = base64.b64encode(mac_digest).decode("ascii")
    file_digest_b64 = base64.b64encode(file_digest).decode("ascii")

    detection_xml = _build_detection_xml(
        package_name=pkg_name,
        setup_file=setup_rel,
        unencrypted_size=unencrypted_size,
        enc_key_b64=enc_key_b64,
        mac_key_b64=mac_key_b64,
        iv_b64=iv_b64,
        mac_b64=mac_b64,
        file_digest_b64=file_digest_b64,
        msi_info=msi_info,
    )

    with zipfile.ZipFile(out_path, mode="w", compression=zipfile.ZIP_STORED) as outer:
        outer.writestr(_INNER_ENTRY, encrypted_blob)
        outer.writestr(_DETECTION_ENTRY, detection_xml.encode("utf-8"))

    return IntuneWinPackageResult(
        output_path=str(out_path),
        setup_file=setup_rel,
        package_name=pkg_name,
        unencrypted_content_size=unencrypted_size,
        encrypted_size=len(encrypted_blob),
        encryption_key_b64=enc_key_b64,
        mac_key_b64=mac_key_b64,
        iv_b64=iv_b64,
        mac_b64=mac_b64,
        file_digest_b64=file_digest_b64,
        detection_xml=detection_xml,
    )


def verify_and_decrypt_intunewin(
    intunewin_path: str | Path,
    *,
    extract_dir: str | Path | None = None,
) -> dict[str, object]:
    """Verify HMAC, decrypt, validate SHA-256 & size, and optionally extract inner ZIP."""
    pkg_path = Path(intunewin_path)
    if not pkg_path.is_file():
        raise FileNotFoundError(f"IntuneWin archive not found: {pkg_path}")

    with zipfile.ZipFile(pkg_path, mode="r") as outer:
        detection_raw = outer.read(_DETECTION_ENTRY)
        encrypted_blob = outer.read(_INNER_ENTRY)

    root = _safe_parse_xml(detection_raw)
    enc = root.find("EncryptionInfo")
    if enc is None:
        raise ValueError("Detection.xml is missing EncryptionInfo element")

    def _req_text(parent: ET.Element, tag: str) -> str:
        node = parent.find(tag)
        if node is None or not node.text:
            raise ValueError(f"Detection.xml is missing required element: {tag}")
        return node.text.strip()

    expected_size = int(_req_text(root, "UnencryptedContentSize"))
    setup_file = _req_text(root, "SetupFile")
    enc_key = base64.b64decode(_req_text(enc, "EncryptionKey"))
    mac_key = base64.b64decode(_req_text(enc, "MacKey"))
    xml_iv = base64.b64decode(_req_text(enc, "InitializationVector"))
    xml_mac = base64.b64decode(_req_text(enc, "Mac"))
    expected_digest = base64.b64decode(_req_text(enc, "FileDigest"))

    if len(encrypted_blob) < 48:
        raise ValueError("Encrypted payload is truncated (shorter than HMAC + IV)")

    blob_mac = encrypted_blob[:32]
    blob_iv = encrypted_blob[32:48]
    ciphertext = encrypted_blob[48:]

    if not hmac.compare_digest(blob_mac, xml_mac):
        raise ValueError("MAC in payload does not match Detection.xml")

    computed_mac = hmac.new(mac_key, blob_iv + ciphertext, hashlib.sha256).digest()
    if not hmac.compare_digest(blob_mac, computed_mac):
        raise ValueError("HMAC-SHA256 verification failed: payload is corrupted or tampered")

    if not hmac.compare_digest(blob_iv, xml_iv):
        raise ValueError("IV in payload does not match Detection.xml")

    decryptor = Cipher(algorithms.AES(enc_key), modes.CBC(blob_iv)).decryptor()
    padded_plaintext = decryptor.update(ciphertext) + decryptor.finalize()
    unpadder = padding.PKCS7(128).unpadder()
    plaintext = unpadder.update(padded_plaintext) + unpadder.finalize()

    if len(plaintext) != expected_size:
        raise ValueError(
            f"Unencrypted size mismatch: expected {expected_size}, got {len(plaintext)}"
        )

    actual_digest = hashlib.sha256(plaintext).digest()
    if not hmac.compare_digest(actual_digest, expected_digest):
        raise ValueError("SHA-256 FileDigest verification failed")

    entries: list[str] = []
    with zipfile.ZipFile(io.BytesIO(plaintext), mode="r") as inner:
        entries = inner.namelist()
        if extract_dir is not None:
            dest = Path(extract_dir).resolve()
            dest.mkdir(parents=True, exist_ok=True)
            for info in inner.infolist():
                if info.is_dir():
                    continue
                target = (dest / info.filename).resolve()
                if not target.is_relative_to(dest):
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                with inner.open(info, "r") as src, target.open("wb") as out:
                    out.write(src.read())

    return {
        "valid": True,
        "setup_file": setup_file,
        "unencrypted_content_size": len(plaintext),
        "entries": entries,
        "inner_zip_bytes": plaintext,
    }

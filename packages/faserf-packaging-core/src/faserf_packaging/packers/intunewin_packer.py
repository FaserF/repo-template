# SPDX-License-Identifier: MIT
"""Pure-Python Microsoft Intune .intunewin / .intunemac builder, inspector, and verifier."""

from __future__ import annotations

import base64
import hashlib
import hmac
import os
import tempfile
import xml.etree.ElementTree as ET
import zipfile
from pathlib import Path

from cryptography.hazmat.primitives import padding
from cryptography.hazmat.primitives.ciphers import Cipher, algorithms, modes

from faserf_packaging.models import IntuneWinPackageResult

_INNER_ENTRY = "IntuneWinPackage/Contents/IntunePackage.intunewin"
_DETECTION_ENTRY = "IntuneWinPackage/Metadata/Detection.xml"
_PROFILE_ID = "ProfileVersion1"
_STREAM_CHUNK = 1024 * 1024


def _safe_parse_xml(xml_bytes: bytes) -> ET.Element:
    if b"<!DOCTYPE" in xml_bytes.upper() or b"<!ENTITY" in xml_bytes.upper():
        raise ValueError("Refusing to parse XML containing DOCTYPE or ENTITY declarations")
    return ET.fromstring(xml_bytes)


def _create_inner_zip_file(source_dir: Path, dest_zip: Path) -> int:
    files = sorted(p for p in source_dir.rglob("*") if p.is_file())
    if not files:
        raise ValueError(f"Source directory contains no files: {source_dir}")
    with zipfile.ZipFile(dest_zip, mode="w", compression=zipfile.ZIP_DEFLATED) as zf:
        for file_path in files:
            zf.write(file_path, arcname=file_path.relative_to(source_dir).as_posix())
    return dest_zip.stat().st_size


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
    """Build an encrypted ``.intunewin`` archive using low-memory chunked streaming I/O."""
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

    enc_key = os.urandom(32)
    mac_key = os.urandom(32)
    iv = os.urandom(16)

    with tempfile.TemporaryDirectory(prefix="iw-stream-") as tmp:
        inner_zip_path = Path(tmp) / "inner.zip"
        cipher_path = Path(tmp) / "cipher.bin"
        blob_path = Path(tmp) / "payload.bin"

        unencrypted_size = _create_inner_zip_file(src_path, inner_zip_path)
        sha256_hasher = hashlib.sha256()
        mac_hasher = hmac.new(mac_key, iv, hashlib.sha256)
        padder = padding.PKCS7(128).padder()
        encryptor = Cipher(algorithms.AES(enc_key), modes.CBC(iv)).encryptor()

        with inner_zip_path.open("rb") as src, cipher_path.open("wb") as enc_out:
            while chunk := src.read(_STREAM_CHUNK):
                sha256_hasher.update(chunk)
                ct = encryptor.update(padder.update(chunk))
                if ct:
                    mac_hasher.update(ct)
                    enc_out.write(ct)
            tail = encryptor.update(padder.finalize()) + encryptor.finalize()
            if tail:
                mac_hasher.update(tail)
                enc_out.write(tail)

        file_digest = sha256_hasher.digest()
        mac_digest = mac_hasher.digest()

        with blob_path.open("wb") as blob_out, cipher_path.open("rb") as enc_in:
            blob_out.write(mac_digest)
            blob_out.write(iv)
            while chunk := enc_in.read(_STREAM_CHUNK):
                blob_out.write(chunk)

        encrypted_size = blob_path.stat().st_size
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
            outer.write(blob_path, arcname=_INNER_ENTRY)
            outer.writestr(_DETECTION_ENTRY, detection_xml.encode("utf-8"))

    return IntuneWinPackageResult(
        output_path=str(out_path),
        setup_file=setup_rel,
        package_name=pkg_name,
        unencrypted_content_size=unencrypted_size,
        encrypted_size=encrypted_size,
        encryption_key_b64=enc_key_b64,
        mac_key_b64=mac_key_b64,
        iv_b64=iv_b64,
        mac_b64=mac_b64,
        file_digest_b64=file_digest_b64,
        detection_xml=detection_xml,
    )


def inspect_intunewin_metadata(
    intunewin_path: str | Path,
    *,
    setup_file_hint: str | None = None,
) -> IntuneWinPackageResult:
    """Parse ``Detection.xml`` inside an existing ``.intunewin`` archive into ``IntuneWinPackageResult``."""
    pkg_path = Path(intunewin_path)
    if not pkg_path.is_file():
        raise FileNotFoundError(f"IntuneWin archive not found: {pkg_path}")

    with zipfile.ZipFile(pkg_path, mode="r") as outer:
        detection_raw = outer.read(_DETECTION_ENTRY)
        encrypted_size = outer.getinfo(_INNER_ENTRY).file_size

    root = _safe_parse_xml(detection_raw)
    enc = root.find("EncryptionInfo")
    if enc is None:
        raise ValueError("Detection.xml is missing EncryptionInfo element")

    def _req(parent: ET.Element, tag: str) -> str:
        node = parent.find(tag)
        if node is None or not node.text:
            raise ValueError(f"Detection.xml is missing required element: {tag}")
        return node.text.strip()

    def _opt(parent: ET.Element, tag: str, default: str = "") -> str:
        node = parent.find(tag)
        return node.text.strip() if node is not None and node.text else default

    return IntuneWinPackageResult(
        output_path=str(pkg_path),
        setup_file=_opt(root, "SetupFile", setup_file_hint or pkg_path.name),
        package_name=_opt(root, "Name", pkg_path.stem),
        unencrypted_content_size=int(_req(root, "UnencryptedContentSize")),
        encrypted_size=encrypted_size,
        encryption_key_b64=_req(enc, "EncryptionKey"),
        mac_key_b64=_req(enc, "MacKey"),
        iv_b64=_req(enc, "InitializationVector"),
        mac_b64=_req(enc, "Mac"),
        file_digest_b64=_req(enc, "FileDigest"),
        file_digest_algorithm=_opt(enc, "FileDigestAlgorithm", "SHA256"),
        profile_identifier=_opt(enc, "ProfileIdentifier", _PROFILE_ID),
        detection_xml=detection_raw.decode("utf-8", errors="replace"),
    )


def build_intunemac(source_pkg_path: str | Path, output_path: str | Path) -> Path:
    """Wrap a macOS ``.pkg`` or ``.dmg`` into an Intune-ready ``.intunemac`` zip container."""
    src = Path(source_pkg_path)
    if not src.is_file():
        raise FileNotFoundError(f"macOS package not found: {src}")
    out = Path(output_path)
    out.parent.mkdir(parents=True, exist_ok=True)
    metadata = ET.Element("PackageInfo", {"version": "1.0"})
    ET.SubElement(metadata, "Name").text = src.stem
    ET.SubElement(metadata, "FileName").text = src.name
    ET.SubElement(metadata, "Size").text = str(src.stat().st_size)
    ET.indent(metadata, space="  ")
    xml_bytes = ET.tostring(metadata, encoding="utf-8", xml_declaration=True)
    with zipfile.ZipFile(out, mode="w", compression=zipfile.ZIP_STORED) as zf:
        zf.write(src, arcname=f"IntuneMacPackage/Contents/{src.name}")
        zf.writestr("IntuneMacPackage/Metadata/Detection.xml", xml_bytes)
    return out


def verify_and_decrypt_intunewin(
    intunewin_path: str | Path,
    *,
    extract_dir: str | Path | None = None,
) -> dict[str, object]:
    """Verify HMAC, decrypt, validate SHA-256 & size, and optionally extract inner ZIP."""
    meta = inspect_intunewin_metadata(intunewin_path)
    pkg_path = Path(intunewin_path)
    with zipfile.ZipFile(pkg_path, mode="r") as outer:
        encrypted_blob = outer.read(_INNER_ENTRY)

    enc_key = base64.b64decode(meta.encryption_key_b64)
    mac_key = base64.b64decode(meta.mac_key_b64)
    xml_iv = base64.b64decode(meta.iv_b64)
    xml_mac = base64.b64decode(meta.mac_b64)
    expected_digest = base64.b64decode(meta.file_digest_b64)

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

    if len(plaintext) != meta.unencrypted_content_size:
        raise ValueError(
            f"Unencrypted size mismatch: expected {meta.unencrypted_content_size}, got {len(plaintext)}"
        )
    if not hmac.compare_digest(hashlib.sha256(plaintext).digest(), expected_digest):
        raise ValueError("SHA-256 FileDigest verification failed")

    with tempfile.TemporaryDirectory(prefix="iw-verify-") as tmp:
        inner_zip = Path(tmp) / "inner.zip"
        inner_zip.write_bytes(plaintext)
        with zipfile.ZipFile(inner_zip, mode="r") as inner:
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
        "setup_file": meta.setup_file,
        "unencrypted_content_size": len(plaintext),
        "entries": entries,
        "inner_zip_bytes": plaintext,
    }

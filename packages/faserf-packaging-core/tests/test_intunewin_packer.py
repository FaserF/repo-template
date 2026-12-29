"""Tests for pure-Python .intunewin packer, round-trip decrypt, and tamper detection."""

from __future__ import annotations

import zipfile
from pathlib import Path

import pytest
from faserf_packaging.packers import build_intunewin, verify_and_decrypt_intunewin


def test_intunewin_round_trip_and_extraction(tmp_path: Path) -> None:
    src = tmp_path / "src"
    src.mkdir()
    (src / "setup.exe").write_bytes(b"MZ" + b"payload-data" * 100)
    sub = src / "config"
    sub.mkdir()
    (sub / "settings.json").write_text('{"mode": "silent"}\n', encoding="utf-8")

    out_dir = tmp_path / "out"
    result = build_intunewin(
        src,
        "setup.exe",
        out_dir,
        package_name="Demo App",
        msi_info={"MsiProductCode": "{12345678-1234-1234-1234-1234567890AB}"},
    )
    assert Path(result.output_path).is_file()
    assert result.unencrypted_content_size > 0
    assert result.encrypted_size == result.unencrypted_content_size + (
        16 - (result.unencrypted_content_size % 16)
    ) + 48
    graph_enc = result.to_graph_encryption_info()
    assert graph_enc["@odata.type"] == "#microsoft.graph.fileEncryptionInfo"
    assert set(graph_enc.keys()) == {
        "@odata.type",
        "encryptionKey",
        "macKey",
        "initializationVector",
        "mac",
        "profileIdentifier",
        "fileDigest",
        "fileDigestAlgorithm",
    }

    with zipfile.ZipFile(result.output_path, "r") as outer:
        assert "IntuneWinPackage/Contents/IntunePackage.intunewin" in outer.namelist()
        assert "IntuneWinPackage/Metadata/Detection.xml" in outer.namelist()

    extract_dir = tmp_path / "extracted"
    verified = verify_and_decrypt_intunewin(result.output_path, extract_dir=extract_dir)
    assert verified["valid"] is True
    assert verified["setup_file"] == "setup.exe"
    assert sorted(verified["entries"]) == ["config/settings.json", "setup.exe"]
    assert (extract_dir / "setup.exe").read_bytes() == (src / "setup.exe").read_bytes()
    assert (extract_dir / "config" / "settings.json").read_text(encoding="utf-8") == '{"mode": "silent"}\n'


def test_intunewin_tamper_detection(tmp_path: Path) -> None:
    src = tmp_path / "src"
    src.mkdir()
    (src / "app.msi").write_bytes(b"synthetic-msi-payload" * 20)
    out_dir = tmp_path / "out"
    result = build_intunewin(src, "app.msi", out_dir)

    tampered = tmp_path / "tampered.intunewin"
    with zipfile.ZipFile(result.output_path, "r") as src_zip, zipfile.ZipFile(tampered, "w") as dst_zip:
        for info in src_zip.infolist():
            raw = bytearray(src_zip.read(info.filename))
            if info.filename.endswith("IntunePackage.intunewin"):
                raw[-1] ^= 0xFF  # flip last ciphertext byte
            dst_zip.writestr(info, bytes(raw))

    with pytest.raises(ValueError, match="HMAC-SHA256 verification failed"):
        verify_and_decrypt_intunewin(tampered)

    mac_tampered = tmp_path / "mac_tampered.intunewin"
    with zipfile.ZipFile(result.output_path, "r") as src_zip, zipfile.ZipFile(mac_tampered, "w") as dst_zip:
        for info in src_zip.infolist():
            raw = bytearray(src_zip.read(info.filename))
            if info.filename.endswith("IntunePackage.intunewin"):
                raw[0] ^= 0x01  # flip first MAC byte
            dst_zip.writestr(info, bytes(raw))

    with pytest.raises(ValueError, match="MAC in payload does not match"):
        verify_and_decrypt_intunewin(mac_tampered)

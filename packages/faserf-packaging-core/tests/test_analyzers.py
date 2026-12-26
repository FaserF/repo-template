"""Tests for EXE, MSI (pure-Python CFB), MSIX, macOS (xar), and nested archive analyzers."""

from __future__ import annotations

import io
import plistlib
import struct
import zipfile
import zlib
from pathlib import Path

from faserf_packaging.analyzers import (
    ArchiveInspector,
    ExeAnalyzer,
    MacOsAnalyzer,
    MsiAnalyzer,
    MsixAnalyzer,
)
from faserf_packaging.analyzers import exe_analyzer as exe_mod
from faserf_packaging.analyzers.msi_analyzer import (
    decode_property_table,
    decode_string_pool,
    encode_msi_stream_name,
)


def _make_pe_bytes(
    *,
    payload: bytes = b"",
    section_name: bytes = b".text",
    signed: bool = False,
) -> bytes:
    """Build a minimal valid PE32 binary suitable for pefile and pure-Python parsing."""
    dos = bytearray(0x80)
    dos[0:2] = b"MZ"
    struct.pack_into("<I", dos, 0x3C, 0x80)

    pe_sig = b"PE\x00\x00"
    coff = struct.pack("<HHIIIHH", 0x014C, 1, 0, 0, 0, 224, 0x0102)

    opt = bytearray(224)
    struct.pack_into("<H", opt, 0, 0x010B)  # PE32
    struct.pack_into("<I", opt, 32, 0x1000)  # SectionAlignment
    struct.pack_into("<I", opt, 36, 0x0200)  # FileAlignment
    struct.pack_into("<I", opt, 56, 0x2000)  # SizeOfImage
    struct.pack_into("<I", opt, 60, 0x0200)  # SizeOfHeaders
    struct.pack_into("<I", opt, 92, 16)  # NumberOfRvaAndSizes
    if signed:
        # IMAGE_DIRECTORY_ENTRY_SECURITY (index 4) at opt + 96 + 4*8 = opt + 128
        struct.pack_into("<II", opt, 128, 0x0200, 0x0040)

    sec_name_padded = section_name.ljust(8, b"\x00")[:8]
    section = sec_name_padded + struct.pack("<IIIIIIHHI", 0x1000, 0x1000, 0x0200, 0x0200, 0, 0, 0, 0, 0x60000020)

    headers = bytes(dos) + pe_sig + coff + bytes(opt) + section
    headers = headers.ljust(0x200, b"\x00")
    body = payload.ljust(0x200, b"\x00")
    return headers + body


def _build_msi_streams(props: dict[str, str], codepage: int = 1252) -> tuple[bytes, bytes, bytes]:
    """Encode a Property dictionary into (_StringPool, _StringData, Property) MSI streams."""
    pool = bytearray(struct.pack("<HH", codepage, 0))
    data = bytearray()
    ordered_strings: list[str] = []
    str_to_id: dict[str, int] = {}

    def intern(text: str) -> int:
        if text not in str_to_id:
            ordered_strings.append(text)
            sid = len(ordered_strings)
            str_to_id[text] = sid
            encoded = text.encode("utf-8" if codepage == 65001 else f"cp{codepage}")
            pool.extend(struct.pack("<HH", len(encoded), 1))
            data.extend(encoded)
        return str_to_id[text]

    key_ids = [intern(k) for k in props]
    val_ids = [intern(v) for v in props.values()]
    prop_stream = bytearray()
    for kid in key_ids:
        prop_stream.extend(struct.pack("<H", kid))
    for vid in val_ids:
        prop_stream.extend(struct.pack("<H", vid))
    return bytes(pool), bytes(data), bytes(prop_stream)


def _build_ole_cfb(streams: dict[str, bytes]) -> bytes:
    """Build a spec-compliant OLE2/CFB v3 file with MiniFAT/MiniStream (readable by olefile)."""
    sector_size = 512
    mini_sector_size = 64
    freed = 0xFFFFFFFF
    end_of_chain = 0xFFFFFFFE
    fat_sect = 0xFFFFFFFD

    # Sector layout: 0=FAT, 1=Directory, 2=MiniFAT, 3..N=MiniStream container.
    minifat_entries: list[int] = []
    ministream = bytearray()
    dir_entries: list[bytes] = []

    def _dir_entry(
        name: str,
        entry_type: int,
        start_sector: int,
        size: int,
        left: int = freed,
        right: int = freed,
        child: int = freed,
    ) -> bytes:
        entry = bytearray(128)
        name_utf16 = (name + "\x00").encode("utf-16le")
        entry[0 : len(name_utf16)] = name_utf16
        struct.pack_into("<H", entry, 64, len(name_utf16))
        entry[66] = entry_type  # 5=Root, 2=Stream
        entry[67] = 1  # black node
        struct.pack_into("<III", entry, 68, left, right, child)
        struct.pack_into("<I", entry, 116, start_sector)
        struct.pack_into("<Q", entry, 120, size)
        return bytes(entry)

    sorted_names = sorted(streams.keys(), key=lambda n: (len(n), n))
    for idx, sname in enumerate(sorted_names):
        raw = streams[sname]
        num_mini = max(1, (len(raw) + mini_sector_size - 1) // mini_sector_size)
        first_mini = len(minifat_entries)
        padded = raw.ljust(num_mini * mini_sector_size, b"\x00")
        ministream.extend(padded)
        for m_idx in range(num_mini):
            is_last = m_idx == num_mini - 1
            minifat_entries.append(end_of_chain if is_last else first_mini + m_idx + 1)
        right = (idx + 2) if idx + 1 < len(sorted_names) else freed
        dir_entries.append(_dir_entry(sname, 2, first_mini, len(raw), right=right))

    num_ms_sectors = max(1, (len(ministream) + sector_size - 1) // sector_size)
    ms_blob = bytes(ministream).ljust(num_ms_sectors * sector_size, b"\x00")

    fat_entries: list[int] = [fat_sect, end_of_chain, end_of_chain]  # 0=FAT, 1=DIR, 2=MiniFAT
    for s_idx in range(num_ms_sectors):
        is_last = s_idx == num_ms_sectors - 1
        fat_entries.append(end_of_chain if is_last else 3 + s_idx + 1)
    fat_padded = fat_entries + [freed] * (128 - len(fat_entries))
    fat_blob = struct.pack("<128I", *fat_padded)

    minifat_padded = minifat_entries + [freed] * (128 - len(minifat_entries))
    minifat_blob = struct.pack("<128I", *minifat_padded)

    root = _dir_entry(
        "Root Entry",
        5,
        3 if dir_entries else end_of_chain,
        len(ministream),
        child=1 if dir_entries else freed,
    )
    dir_blob = (root + b"".join(dir_entries)).ljust(sector_size, b"\x00")

    header = bytearray(512)
    header[0:8] = b"\xd0\xcf\x11\xe0\xa1\xb1\x1a\xe1"
    struct.pack_into("<H", header, 24, 0x003E)  # minor version
    struct.pack_into("<H", header, 26, 0x0003)  # major version v3
    struct.pack_into("<H", header, 28, 0xFFFE)  # little endian
    struct.pack_into("<H", header, 30, 9)  # sector shift 512
    struct.pack_into("<H", header, 32, 6)  # mini sector shift 64
    struct.pack_into("<I", header, 44, 1)  # 1 FAT sector
    struct.pack_into("<I", header, 48, 1)  # first dir sector = 1
    struct.pack_into("<I", header, 56, 0x1000)  # standard mini stream cutoff = 4096
    struct.pack_into("<I", header, 60, 2)  # first mini FAT sector = 2
    struct.pack_into("<I", header, 64, 1)  # 1 mini FAT sector
    struct.pack_into("<I", header, 68, end_of_chain)  # first DIFAT sector
    struct.pack_into("<I", header, 76, 0)  # DIFAT[0] = sector 0 (FAT)
    for i in range(1, 109):
        struct.pack_into("<I", header, 76 + i * 4, freed)

    return bytes(header) + fat_blob + dir_blob + minifat_blob + ms_blob


def _build_fake_xar(files: dict[str, bytes]) -> bytes:
    """Create a minimal pure-Python xar (.pkg) archive with zlib-compressed XML TOC."""
    heap = bytearray()
    file_nodes: list[str] = []
    for name, content in files.items():
        offset = len(heap)
        heap.extend(content)
        file_nodes.append(
            f"<file><name>{name}</name><data>"
            f"<offset>{offset}</offset><length>{len(content)}</length>"
            f'<encoding style="application/octet-stream"/>'
            f"</data></file>"
        )
    toc_xml = f'<?xml version="1.0" encoding="UTF-8"?><xar><toc>{"".join(file_nodes)}</toc></xar>'.encode("utf-8")
    toc_comp = zlib.compress(toc_xml)
    header = struct.pack(">4sHHQQI", b"xar!", 28, 1, len(toc_comp), len(toc_xml), 1)
    return header + toc_comp + bytes(heap)


def test_exe_analyzer_engines_and_pure_python_fallback(tmp_path: Path, monkeypatch) -> None:
    analyzer = ExeAnalyzer()
    assert len(analyzer.SUPPORTED_ENGINES) >= 23

    cases = [
        ("nsis.exe", b".ndata", b"", "NSIS", "/S"),
        ("inno.exe", b".text", b"Inno Setup Setup Data", "Inno Setup", "/VERYSILENT"),
        ("wix.exe", b".wixburn", b"WixBundleManifest", "WiX Burn Bundle", "/quiet"),
        ("ishield.exe", b".text", b"InstallShield Wizard", "InstallShield", "/s"),
        ("squirrel.exe", b".text", b"--squirrel-install", "Squirrel (Electron)", "--silent"),
        ("vc_redist.x64.exe", b".text", b"Microsoft Visual C++", "Visual C++ Redistributable", "/quiet"),
    ]
    for fname, section, payload, expected_engine, expected_switch in cases:
        exe_path = tmp_path / fname
        exe_path.write_bytes(_make_pe_bytes(payload=payload, section_name=section, signed=True))
        result = analyzer.analyze(exe_path)
        assert result.installer_type == expected_engine
        assert expected_switch in result.install_switches
        assert result.is_signed is True
        assert result.sha256 and len(result.sha256) == 64

    # Verify pure-Python PE parser fallback works when pefile is unavailable.
    monkeypatch.setattr(exe_mod, "pefile", None)
    fallback_exe = tmp_path / "fallback_inno.exe"
    fallback_exe.write_bytes(_make_pe_bytes(payload=b"Inno Setup", signed=False))
    res = analyzer.analyze(fallback_exe)
    assert res.installer_type == "Inno Setup"
    assert res.is_signed is False

    bad_exe = tmp_path / "corrupt.exe"
    bad_exe.write_bytes(b"NOT_A_PE_FILE")
    bad_res = analyzer.analyze(bad_exe)
    assert bad_res.is_corrupted is True


def test_msi_analyzer_pure_python_cfb_streams(tmp_path: Path) -> None:
    expected = {
        "ProductCode": "{11111111-2222-3333-4444-555555555555}",
        "UpgradeCode": "{AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE}",
        "ProductName": "Example App",
        "ProductVersion": "2.4.1",
        "Manufacturer": "Example Corp",
        "ProductLanguage": "1033",
    }
    pool, data, prop_table = _build_msi_streams(expected, codepage=1252)

    # Confirm direct decoder helper works including extended-length entries.
    strings, width = decode_string_pool(pool, data)
    assert width == 2
    assert decode_property_table(prop_table, strings, width) == expected

    msi_bytes = _build_ole_cfb(
        {
            encode_msi_stream_name("_StringPool"): pool,
            encode_msi_stream_name("_StringData"): data,
            encode_msi_stream_name("Property"): prop_table,
        }
    )
    msi_path = tmp_path / "example.msi"
    msi_path.write_bytes(msi_bytes)

    analyzer = MsiAnalyzer()
    assert analyzer.can_analyze(msi_path)
    meta = analyzer.analyze(msi_path)
    assert meta.source == "cfb"
    assert meta.confidence == 1.0
    assert meta.product_code == expected["ProductCode"]
    assert meta.upgrade_code == expected["UpgradeCode"]
    assert meta.product_name == expected["ProductName"]
    assert meta.product_version == expected["ProductVersion"]
    assert meta.manufacturer == expected["Manufacturer"]
    assert meta.product_language == expected["ProductLanguage"]

    analysis = meta.to_analysis()
    assert expected["ProductCode"] in analysis.uninstall_switches


def test_msi_string_pool_extended_length() -> None:
    long_text = "L" * 70000
    pool = bytearray(struct.pack("<HH", 65001, 0))
    pool.extend(struct.pack("<HHI", 0, 1, len(long_text)))
    data = long_text.encode("utf-8")
    strings, width = decode_string_pool(bytes(pool), data)
    assert width == 2
    assert strings[1] == long_text


def test_msix_analyzer(tmp_path: Path) -> None:
    manifest = """<?xml version="1.0" encoding="utf-8"?>
<Package xmlns="http://schemas.microsoft.com/appx/manifest/foundation/windows10">
  <Identity Name="Example.MyApp" Publisher="CN=Example Corp" Version="1.2.3.0" ProcessorArchitecture="x64" />
  <Properties>
    <DisplayName>My App</DisplayName>
    <PublisherDisplayName>Example Corp</PublisherDisplayName>
    <Description>Sample MSIX app</Description>
  </Properties>
  <Capabilities>
    <Capability Name="internetClient" />
  </Capabilities>
  <Applications>
    <Application Id="App" Executable="MyApp.exe" />
  </Applications>
</Package>"""
    msix_path = tmp_path / "sample.msix"
    with zipfile.ZipFile(msix_path, "w") as zf:
        zf.writestr("AppxManifest.xml", manifest)

    analyzer = MsixAnalyzer()
    assert analyzer.can_analyze(msix_path)
    meta = analyzer.analyze(msix_path)
    assert meta.identity_name == "Example.MyApp"
    assert meta.publisher == "CN=Example Corp"
    assert meta.version == "1.2.3.0"
    assert meta.architecture == "x64"
    assert meta.display_name == "My App"
    assert meta.capabilities == ["internetClient"]
    assert meta.applications == [{"Id": "App", "Executable": "MyApp.exe"}]


def test_macos_analyzer_pkg_and_app_zip(tmp_path: Path) -> None:
    dist_xml = b'<installer-gui-script><title>Sample Tool</title><pkg-ref id="com.example.tool" version="3.0.1"/></installer-gui-script>'
    pkg_info = b'<pkg-info identifier="com.example.tool" version="3.0.1"/>'
    pkg_path = tmp_path / "sample.pkg"
    pkg_path.write_bytes(_build_fake_xar({"Distribution": dist_xml, "PackageInfo": pkg_info}))

    analyzer = MacOsAnalyzer()
    assert analyzer.can_analyze(pkg_path)
    pkg_meta = analyzer.analyze(pkg_path)
    assert pkg_meta.package_kind == "pkg"
    assert pkg_meta.bundle_id == "com.example.tool"
    assert pkg_meta.product_name == "Sample Tool"
    assert pkg_meta.product_version == "3.0.1"
    assert pkg_meta.confidence == 1.0

    plist_bytes = plistlib.dumps(
        {
            "CFBundleIdentifier": "com.example.desktop",
            "CFBundleName": "Desktop App",
            "CFBundleShortVersionString": "4.2.0",
            "CFBundlePackageType": "APPL",
            "LSMinimumSystemVersion": "14.0",
        }
    )
    zip_app = tmp_path / "Desktop.zip"
    with zipfile.ZipFile(zip_app, "w") as zf:
        zf.writestr("Desktop.app/Contents/Info.plist", plist_bytes)
    zip_meta = analyzer.analyze(zip_app)
    assert zip_meta.bundle_id == "com.example.desktop"
    assert zip_meta.min_os_version == "14.0"


def test_archive_inspector_nested_zip_and_heuristics(tmp_path: Path) -> None:
    inner_buf = io.BytesIO()
    with zipfile.ZipFile(inner_buf, "w") as izf:
        izf.writestr("setup.exe", _make_pe_bytes(payload=b"NullsoftInst", section_name=b".ndata"))

    outer_zip = tmp_path / "bundle.zip"
    with zipfile.ZipFile(outer_zip, "w") as ozf:
        ozf.writestr("nested.zip", inner_buf.getvalue())

    inspector = ArchiveInspector()
    inspection = inspector.inspect(outer_zip, depth=1, max_depth=2)
    assert inspection.archive_format == "zip"
    assert len(inspection.nested_findings) == 1
    assert inspection.nested_findings[0].installer_type == "NSIS"
    assert inspector.detect_silent_disabled("Error: silent mode is disabled") is not None
    engine, switches = inspector.analyze_help_text("Inno Setup Options: /VERYSILENT /NORESTART")
    assert engine == "Inno Setup"
    assert "/VERYSILENT" in switches

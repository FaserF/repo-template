"""PE/EXE installer engine analyzer with optional pefile and pure-Python fallback."""

from __future__ import annotations

import hashlib
import logging
import struct
from dataclasses import dataclass
from pathlib import Path

from faserf_packaging.models import InstallerAnalysis

logger = logging.getLogger(__name__)

try:
    import pefile  # type: ignore[import-untyped]
except ImportError:
    pefile = None

_COMMON_SWITCHES: tuple[bytes, ...] = (
    b"/S",
    b"/s",
    b"/silent",
    b"/SILENT",
    b"/quiet",
    b"/QUIET",
    b"-q",
    b"-silent",
    b"/VERYSILENT",
    b"/SUPPRESSMSGBOXES",
    b"--silent",
    b"--quiet",
    b"/qn",
    b"/passive",
    b"/norestart",
)


@dataclass(frozen=True)
class _EngineRule:
    engine_name: str
    install_switches: tuple[str, ...]
    uninstall_switches: tuple[str, ...]
    confidence: float
    markers: tuple[bytes, ...] = ()
    section_markers: tuple[bytes, ...] = ()
    filename_prefixes: tuple[str, ...] = ()
    filename_contains: tuple[str, ...] = ()
    detection_hint: str = ""
    require_secondary_markers: tuple[bytes, ...] = ()


_ENGINE_RULES: tuple[_EngineRule, ...] = (
    _EngineRule(
        engine_name="NSIS",
        install_switches=("/S",),
        uninstall_switches=("/S",),
        confidence=0.9,
        markers=(b"NullsoftInst",),
        section_markers=(b".ndata",),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Inno Setup",
        install_switches=("/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART", "/ALLUSERS"),
        uninstall_switches=("/VERYSILENT", "/SUPPRESSMSGBOXES", "/NORESTART"),
        confidence=0.9,
        markers=(b"Inno Setup", "Inno Setup".encode("utf-16le")),
        detection_hint="registry:inno_is1",
    ),
    _EngineRule(
        engine_name="InstallShield",
        install_switches=("/s", '/v"/qn"'),
        uninstall_switches=("/s", "/x", '/v"/qn"'),
        confidence=0.8,
        markers=(b"InstallShield",),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="7-Zip SFX",
        install_switches=("/S",),
        uninstall_switches=("/S",),
        confidence=0.9,
        markers=(
            b"7z\xbc\xaf\x27\x1c",
            b"7-Zip SFX",
            b"7z SFX",
            b"Oleg N. Scherbakov",
            b"7zS.sfx",
            b"7zSD.sfx",
        ),
        detection_hint="file:install_dir",
    ),
    _EngineRule(
        engine_name="MSIX Bundle",
        install_switches=(),
        uninstall_switches=(),
        confidence=0.85,
        markers=(b"AppxManifest.xml", b"AppxBundleManifest.xml", b"MSIXPackage"),
        detection_hint="msix:package_family",
    ),
    _EngineRule(
        engine_name="Portable App (PyInstaller)",
        install_switches=(),
        uninstall_switches=(),
        confidence=0.9,
        markers=(b"_MEIPASS", b"PyInstaller", b"pyi_", b"_pyi_main"),
        section_markers=(b"_MEIPASS", b"PYI"),
        detection_hint="file:portable_exe",
    ),
    _EngineRule(
        engine_name="PortableApps.com",
        install_switches=(),
        uninstall_switches=(),
        confidence=0.95,
        markers=(
            b"PortableApps.com",
            b"PortableApps.comLauncher",
            b"PortableApps.comInstaller",
        ),
        detection_hint="file:portable_exe",
    ),
    _EngineRule(
        engine_name="Portable App (cx_Freeze)",
        install_switches=(),
        uninstall_switches=(),
        confidence=0.8,
        markers=(b"cx_Freeze", b"cx-freeze"),
        detection_hint="file:portable_exe",
    ),
    _EngineRule(
        engine_name="WiX Burn Bundle",
        install_switches=("/quiet", "/norestart"),
        uninstall_switches=("/uninstall", "/quiet", "/norestart"),
        confidence=0.85,
        markers=(
            b".wixburn",
            b"WixBurn",
            b"burn.manifest",
            b"BootstrapperApplication",
            b"WixBundleManifest",
        ),
        section_markers=(b".wixburn",),
        detection_hint="registry:bundle_provider_key",
    ),
    _EngineRule(
        engine_name="Advanced Installer",
        install_switches=("/exenoui", "/qn"),
        uninstall_switches=("/exenoui", "/x", "/qn"),
        confidence=0.8,
        markers=(b"Advanced Installer", b"Caphyon", b"advancedinstaller"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Wise Installer",
        install_switches=("/S",),
        uninstall_switches=("/S",),
        confidence=0.8,
        markers=(b"Wise Installation", b"WiseMain", b"WISESCRIPT"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Setup Factory",
        install_switches=("/S",),
        uninstall_switches=("/S",),
        confidence=0.75,
        markers=(b"Setup Factory", b"Indigo Rose"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Squirrel (Electron)",
        install_switches=("--silent",),
        uninstall_switches=("--uninstall", "--silent"),
        confidence=0.8,
        markers=(b"Squirrel", b"squirrel.exe", b"--squirrel", b"Update.exe"),
        detection_hint="file:localappdata_app",
    ),
    _EngineRule(
        engine_name="HP SoftPaq / HP Installer",
        install_switches=("-s", "-e"),
        uninstall_switches=("-s", "-u"),
        confidence=0.85,
        markers=(b"Hewlett-Packard", b"HP Inc."),
        require_secondary_markers=(b"SoftPaq", b"Setup"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Dell Update Package",
        install_switches=("/s", "/l=install.log"),
        uninstall_switches=("/s", "/u"),
        confidence=0.85,
        markers=(
            b"Dell Inc.",
            b"Dell Update Package",
            b"DUP Framework",
            b"Dell Command",
            b"Dell Technologies",
            "Dell".encode("utf-16le"),
        ),
        filename_contains=("dell-command", "dellcommand", "dell_command", "dell-update", "dellupdate"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="SAP Installer",
        install_switches=("/Silent",),
        uninstall_switches=("/Uninstall", "/Silent"),
        confidence=0.8,
        markers=(b"SAP SE", b"SAP AG", b"SAP Setup", b"SAPCAR", b"SAPSetup"),
        detection_hint="registry:sap_setup",
    ),
    _EngineRule(
        engine_name="Lenovo System Update",
        install_switches=("/SILENT", "/VERYSILENT", "/NOREBOOT"),
        uninstall_switches=("/SILENT", "/UNINSTALL"),
        confidence=0.8,
        markers=(
            b"Lenovo",
            b"ThinkPad",
            b"ThinkCentre",
            b"Lenovo System Update",
            b"Lenovo Vantage",
        ),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Intel Installer Framework",
        install_switches=("-s", "-a", "-s2", "-norestart"),
        uninstall_switches=("-s", "-u"),
        confidence=0.8,
        markers=(
            b"Intel Corporation",
            b"Intel(R)",
            b"Intel Driver",
            b"Intel Setup",
            b"Intel PROSet",
        ),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="NVIDIA Installer",
        install_switches=("-s", "-noreboot", "-clean"),
        uninstall_switches=("-s", "-uninstall"),
        confidence=0.8,
        markers=(b"NVIDIA Corporation", b"NVIDIA", b"GeForce", b"nv_disp", b"nvoglv"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="AMD/ATI Installer",
        install_switches=("/S",),
        uninstall_switches=("/S", "/U"),
        confidence=0.75,
        markers=(
            b"Advanced Micro Devices",
            b"AMD Software",
            b"ATI Technologies",
            b"Radeon",
            b"AMD Catalyst",
        ),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Visual C++ Redistributable",
        install_switches=("/quiet", "/norestart"),
        uninstall_switches=("/uninstall", "/quiet", "/norestart"),
        confidence=0.9,
        markers=(
            b"Visual C++",
            b"VC++ Redistributable",
            b"vcredist",
            b"Microsoft Visual C++",
        ),
        filename_contains=("vcredist", "vc_redist"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Java/Oracle Installer",
        install_switches=("/s", "INSTALL_SILENT=1", "STATIC=0"),
        uninstall_switches=("/s", "REMOVEOUTOFDATEJRES=1"),
        confidence=0.8,
        markers=(b"Oracle Corporation", b"Java(TM)", b"Java Runtime", b"jre-", b"jdk-"),
        filename_prefixes=("jre", "jdk"),
        detection_hint="registry:uninstall",
    ),
    _EngineRule(
        engine_name="Portable Application (Generic)",
        install_switches=(),
        uninstall_switches=(),
        confidence=0.6,
        markers=(
            b"BoxedAppScanner",
            b"Enigma Virtual Box",
            b"VMWare ThinApp",
            b"Turbo Studio",
            b"Spoon Studio",
            b"Cameyo",
            b"Evalaze",
        ),
        detection_hint="file:portable_exe",
    ),
)


def _compute_sha256(file_path: Path) -> str:
    digest = hashlib.sha256()
    with file_path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _parse_pe_pure_python(data: bytes) -> tuple[bool, list[bytes], bool]:
    """Parse minimal PE headers in pure Python.

    Returns ``(is_valid_pe, section_names, has_security_directory)``.
    """
    if len(data) < 64 or data[:2] != b"MZ":
        return False, [], False
    pe_offset = struct.unpack_from("<I", data, 0x3C)[0]
    if pe_offset + 24 > len(data) or data[pe_offset : pe_offset + 4] != b"PE\x00\x00":
        return False, [], False

    coff_offset = pe_offset + 4
    num_sections = struct.unpack_from("<H", data, coff_offset + 2)[0]
    opt_header_size = struct.unpack_from("<H", data, coff_offset + 16)[0]
    opt_offset = coff_offset + 20

    has_signature = False
    if opt_header_size >= 16 and opt_offset + 2 <= len(data):
        magic = struct.unpack_from("<H", data, opt_offset)[0]
        # IMAGE_DIRECTORY_ENTRY_SECURITY is data directory index 4 (offset 128 in PE32, 144 in PE32+)
        dd_offset = opt_offset + (96 if magic == 0x10B else 112 if magic == 0x20B else 0)
        sec_offset = dd_offset + 4 * 8
        if dd_offset and sec_offset + 8 <= len(data):
            sec_rva, sec_size = struct.unpack_from("<II", data, sec_offset)
            has_signature = sec_rva > 0 and sec_size > 0

    sections: list[bytes] = []
    section_table_offset = opt_offset + opt_header_size
    for idx in range(min(num_sections, 96)):
        entry = section_table_offset + idx * 40
        if entry + 8 > len(data):
            break
        raw_name = data[entry : entry + 8].rstrip(b"\x00")
        sections.append(raw_name)

    return True, sections, has_signature


class ExeAnalyzer:
    """Analyze Windows PE/EXE installers and infer engine & silent switches."""

    SUPPORTED_ENGINES: tuple[str, ...] = tuple(r.engine_name for r in _ENGINE_RULES)

    def can_analyze(self, file_path: Path) -> bool:
        return file_path.is_file() and file_path.suffix.lower() in {".exe", ".msixbundle"}

    def analyze(self, file_path: Path) -> InstallerAnalysis:
        path = Path(file_path)
        analysis = InstallerAnalysis(
            file_path=str(path),
            installer_type="Unknown",
            sha256=_compute_sha256(path),
        )

        # Read up to 2 MB for fast signature scanning
        with path.open("rb") as fh:
            data = fh.read(2 * 1024 * 1024)

        is_pe, sections, is_signed = self._inspect_pe(path, data, analysis)
        if not is_pe:
            analysis.installer_type = "Unknown EXE"
            analysis.is_corrupted = True
            analysis.corruption_reason = "Not a valid PE file"
            return analysis

        analysis.is_signed = is_signed
        name_lower = path.name.lower()
        if b"SilentModeDisabled" in data or b"RequireGUI" in data:
            analysis.silent_disabled_reason = "Installer binary marks silent mode disabled (SilentModeDisabled/RequireGUI)"

        for rule in _ENGINE_RULES:
            if self._matches_rule(rule, data, sections, name_lower, analysis.properties):
                analysis.installer_type = rule.engine_name
                analysis.install_switches = list(rule.install_switches)
                analysis.uninstall_switches = list(rule.uninstall_switches)
                analysis.confidence = rule.confidence
                if rule.detection_hint:
                    analysis.detection_hints.append(rule.detection_hint)
                from faserf_packaging.analyzers.switch_explainer import explain_switches

                analysis.switch_explanations = explain_switches(analysis.install_switches, rule.engine_name)
                return analysis

        found_switches = self._scan_switches(data)
        if found_switches:
            analysis.installer_type = "Unknown EXE (Switches Found)"
            analysis.install_switches = found_switches
            analysis.detection_hints.append("registry:uninstall")
            analysis.confidence = 0.5
            from faserf_packaging.analyzers.switch_explainer import explain_switches

            analysis.switch_explanations = explain_switches(found_switches, analysis.installer_type)
        elif self._has_loose_portable_markers(data):
            analysis.installer_type = "Likely Portable Application"
            analysis.detection_hints.append("file:portable_exe")
            analysis.confidence = 0.4

        return analysis

    def _inspect_pe(
        self,
        path: Path,
        data: bytes,
        analysis: InstallerAnalysis,
    ) -> tuple[bool, list[bytes], bool]:
        if pefile is not None:
            try:
                pe = pefile.PE(str(path), fast_load=False)
                try:
                    sections = [s.Name.rstrip(b"\x00") for s in pe.sections]
                    sec_dir = pe.OPTIONAL_HEADER.DATA_DIRECTORY[4]
                    is_signed = bool(sec_dir.VirtualAddress > 0 and sec_dir.Size > 0)
                    self._extract_pe_version_info(pe, analysis)
                    return True, sections, is_signed
                finally:
                    pe.close()
            except pefile.PEFormatError:
                return False, [], False
            except Exception as exc:
                logger.debug("pefile fallback triggered for %s: %s", path, exc)

        return _parse_pe_pure_python(data)

    @staticmethod
    def _extract_pe_version_info(pe: object, analysis: InstallerAnalysis) -> None:
        file_info_groups = getattr(pe, "FileInfo", None)
        if not file_info_groups:
            return
        for group in file_info_groups:
            for entry in group:
                string_tables = getattr(entry, "StringTable", None)
                if not string_tables:
                    continue
                for table in string_tables:
                    for raw_key, raw_val in table.entries.items():
                        key = raw_key.decode("utf-8", errors="replace")
                        val = raw_val.decode("utf-8", errors="replace").strip()
                        if not val:
                            continue
                        analysis.properties[key] = val
                        if key == "ProductName":
                            analysis.product_name = val
                        elif key == "FileDescription" and not analysis.product_name:
                            analysis.product_name = val
                        elif key == "ProductVersion":
                            analysis.product_version = val
                        elif key == "CompanyName":
                            analysis.manufacturer = val

    @staticmethod
    def _matches_rule(
        rule: _EngineRule,
        data: bytes,
        sections: list[bytes],
        name_lower: str,
        properties: dict[str, str],
    ) -> bool:
        if any(sec_marker in sec for sec_marker in rule.section_markers for sec in sections):
            return True

        if rule.filename_contains and any(pat in name_lower for pat in rule.filename_contains):
            return True

        if rule.filename_prefixes and any(name_lower.startswith(pre) for pre in rule.filename_prefixes):
            return True

        if rule.require_secondary_markers:
            has_primary = any(m in data for m in rule.markers)
            has_secondary = any(m in data for m in rule.require_secondary_markers)
            if has_primary and has_secondary:
                return True
            return False

        if any(marker in data for marker in rule.markers):
            return True

        if rule.engine_name == "PortableApps.com":
            return any("PortableApps.com" in val for val in properties.values())

        return False

    @staticmethod
    def _scan_switches(data: bytes) -> list[str]:
        found: list[str] = []
        for switch in _COMMON_SWITCHES:
            if switch in data:
                decoded = switch.decode("ascii")
                if decoded not in found:
                    found.append(decoded)
        return found

    @staticmethod
    def _has_loose_portable_markers(data: bytes) -> bool:
        weak = (b"App\\AppInfo", b"Data\\Settings", b"Portable")
        return sum(1 for marker in weak if marker in data) >= 2

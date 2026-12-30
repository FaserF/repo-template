#!/usr/bin/env python3
"""Source-code scanners for universal i18n checks.

Provides:
- Hardcoded Compose Text("...") literal detection (opt-in via .i18n-check.json)
- Desktop tr("key") reference verification against i18n/values/strings.xml
- Flutter/Dart l10n.get('key') / l10n.getWith('key', ...) reference verification
"""

from __future__ import annotations

import os
import re
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

from i18n_formats import (
    SKIP_DIRS,
    Issue,
    LocaleSuite,
    _is_ignored,
    _load_structured,
    _normalize_lang,
)

COMPOSE_TEXT_RE = re.compile(
    r'\b(?:androidx\.compose\.(?:material3?|tv\.material3)\.)?Text\s*\(\s*(?:text\s*=\s*)?"((?:\\.|[^"\\$])+)"'
)
DESKTOP_TR_RE = re.compile(r'\b(?:tr|bundle\.get)\s*\(\s*"([a-zA-Z0-9_.-]+)"')
DART_GET_RE = re.compile(r"""l10n\.get(?:With)?\(\s*['"]([^'"]+)['"]""")
LETTER_RE = re.compile(r"[A-Za-zÀ-ÖØ-öø-ÿ]{2,}")
URL_OR_MIME_RE = re.compile(
    r"^(?:https?://|[a-z]+/[a-z0-9.+-]+|#[0-9a-fA-F]{3,8}|[A-Z0-9_]+)$"
)

DEFAULT_BRAND_ALLOWLIST = frozenset(
    {
        "Android TV",
        "Google TV",
        "Smart Home Launcher",
        "Home Assistant",
        "Media Hub",
        "Jellyfin",
        "Seerr",
        "Hermes",
        "OmniRoute",
        "Shizuku",
        "Ambilight",
        "MQTT",
        "ADB",
        "HDR",
        "SDR",
        "FPS",
        "OK",
        "TV",
        "PC",
        "IP",
        "ID",
        "AI",
        "QR",
        "PIN",
        "URL",
        "LAN",
        "WLAN",
        "Wi-Fi",
        "HDMI",
        "CEC",
        "CEC/IR",
        "Bluetooth",
        "YouTube",
        "SmartTube",
        "Spotify",
        "Cast",
        "DPAD",
        "D-Pad",
        "mpv",
        "libmpv",
        "ExoPlayer",
        "Media3",
        "Plex",
        "Emby",
        "Kodi",
        "HTTPS",
        "HTTP",
        "JSON",
        "YAML",
        "XML",
        "API",
        "OTA",
        "APK",
        "GitHub",
        "Forgejo",
        "Morphe",
        "OpenWrt",
        "Pixel",
        "Windows",
        "Linux",
        "macOS",
        "English",
        "Deutsch",
        "HD",
        "4K",
        "UHD",
        "FHD",
        "Dolby Vision",
        "HDR10+",
        "HDR10",
        "PCM",
        "FLAC",
        "AAC",
        "DTS",
        "AC3",
        "EAC3",
        "HEVC",
        "AV1",
        "VP9",
        "H.264",
        "H.265",
        "v1",
        "v2",
        "v3",
        "0 ms",
        "2h",
        "IPTV",
    }
)


def _is_ignorable_literal(lit: str, allowlist: set[str]) -> bool:
    s = lit.strip()
    if not s or s in allowlist:
        return True
    if not LETTER_RE.search(s):
        return True
    if URL_OR_MIME_RE.match(s) and " " not in s:
        return True
    return False


def scan_compose_hardcoded(repo_root: Path, config: dict[str, Any]) -> list[Issue]:
    issues: list[Issue] = []
    ignore_paths = list(config.get("ignore_paths", []))
    allowlist = set(DEFAULT_BRAND_ALLOWLIST) | set(
        config.get("hardcoded_allowlist", [])
    )
    scan_paths = config.get("scan_paths") or ["."]
    skip_dirs = SKIP_DIRS | {"test", "androidTest", "tests"}

    for sp in scan_paths:
        base = (repo_root / sp).resolve()
        if not base.exists():
            continue
        for dirpath, dirnames, filenames in os.walk(base):
            dirnames[:] = sorted(d for d in dirnames if d not in skip_dirs)
            cur = Path(dirpath)
            rel_dir = cur.relative_to(repo_root.resolve()).as_posix()
            if _is_ignored(rel_dir, ignore_paths):
                dirnames[:] = []
                continue
            for fname in sorted(filenames):
                if not fname.endswith(".kt"):
                    continue
                fp = cur / fname
                rel = fp.relative_to(repo_root.resolve()).as_posix()
                if _is_ignored(rel, ignore_paths):
                    continue
                try:
                    lines = fp.read_text(encoding="utf-8").splitlines()
                except (UnicodeDecodeError, OSError):
                    continue
                for idx, line in enumerate(lines, 1):
                    if "i18n-ignore" in line or line.strip().startswith("//"):
                        continue
                    for m in COMPOSE_TEXT_RE.finditer(line):
                        lit = m.group(1)
                        if _is_ignorable_literal(lit, allowlist):
                            continue
                        issues.append(
                            Issue(
                                "error",
                                "compose-hardcoded",
                                f"{rel}:{idx}",
                                f'Hardcoded Compose Text("{lit}") — use stringResource(...) or tr(...) (or // i18n-ignore)',
                            )
                        )
    return issues


def scan_desktop_tr_keys(repo_root: Path, suites: list[LocaleSuite]) -> list[Issue]:
    issues: list[Issue] = []
    desktop_suites = [s for s in suites if s.kind == "desktop_xml"]
    for suite in desktop_suites:
        en_keys = set(suite.locales.get("en", {}).keys())
        if not en_keys:
            continue
        # Walk up from resources/i18n -> main
        main_dir = suite.root.parent.parent
        if not main_dir.is_dir():
            continue
        for dirpath, dirnames, filenames in os.walk(main_dir):
            dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
            for fname in sorted(filenames):
                if not fname.endswith(".kt"):
                    continue
                fp = Path(dirpath) / fname
                rel = fp.relative_to(repo_root).as_posix()
                try:
                    lines = fp.read_text(encoding="utf-8").splitlines()
                except (UnicodeDecodeError, OSError):
                    continue
                for idx, line in enumerate(lines, 1):
                    if line.strip().startswith("//"):
                        continue
                    for m in DESKTOP_TR_RE.finditer(line):
                        key = m.group(1)
                        if key not in en_keys:
                            issues.append(
                                Issue(
                                    "error",
                                    suite.name,
                                    f"{rel}:{idx}",
                                    f'Unknown Desktop i18n key "{key}" (missing in EN strings.xml)',
                                )
                            )
    return issues


def scan_dart_l10n_keys(repo_root: Path, suites: list[LocaleSuite]) -> list[Issue]:
    issues: list[Issue] = []
    for suite in suites:
        if suite.kind != "flutter_dart":
            continue
        en_keys = set(suite.locales.get("en", {}).keys())
        if not en_keys:
            continue
        # Find nearest `lib` directory above app_localizations.dart
        lib_dir = next((p for p in suite.root.parents if p.name == "lib"), None)
        if lib_dir is None:
            continue
        for dirpath, dirnames, filenames in os.walk(lib_dir):
            dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
            for fname in sorted(filenames):
                if not fname.endswith(".dart"):
                    continue
                fp = Path(dirpath) / fname
                rel = fp.relative_to(repo_root).as_posix()
                try:
                    text = fp.read_text(encoding="utf-8")
                except (UnicodeDecodeError, OSError):
                    continue
                for m in DART_GET_RE.finditer(text):
                    key = m.group(1)
                    if "$" in key:
                        continue
                    if key not in en_keys:
                        issues.append(
                            Issue(
                                "error",
                                suite.name,
                                rel,
                                f'Dart l10n key "{key}" used in code is missing in EN localization map',
                            )
                        )
    return issues


def _parse_dart_locale_map(text: str) -> dict[str, dict[str, str]]:
    locales: dict[str, dict[str, str]] = {}
    start = text.find("localizedValues")
    if start < 0:
        return locales
    brace_start = text.find("{", start)
    if brace_start < 0:
        return locales
    lang_re = re.compile(r"['\"]([a-z]{2,3}(?:[-_][A-Za-z0-9]{2,8})?)['\"]\s*:\s*\{")
    pair_re = re.compile(
        r"['\"]([^'\"\\]+)['\"]\s*:\s*('(?:\\.|[^'\\])*'|\"(?:\\.|[^\"\\])*\")"
    )
    pos = brace_start + 1
    while pos < len(text):
        m = lang_re.search(text, pos)
        if not m:
            break
        lang = _normalize_lang(m.group(1))
        depth = 1
        i = m.end()
        in_str: str | None = None
        while i < len(text) and depth > 0:
            ch = text[i]
            if in_str:
                if ch == "\\":
                    i += 2
                    continue
                if ch == in_str:
                    in_str = None
            elif ch in ("'", '"'):
                in_str = ch
            elif ch == "/" and i + 1 < len(text) and text[i + 1] == "/":
                nl = text.find("\n", i)
                i = len(text) if nl < 0 else nl + 1
                continue
            elif ch == "{":
                depth += 1
            elif ch == "}":
                depth -= 1
            i += 1
        block = text[m.end() : i - 1]
        entries: dict[str, str] = {}
        for pm in pair_re.finditer(block):
            entries[pm.group(1)] = (
                pm.group(2)[1:-1]
                .replace("\\'", "'")
                .replace('\\"', '"')
                .replace("\\n", "\n")
            )
        locales[lang] = entries
        pos = i
    return locales


def discover_flutter_suites(
    repo_root: Path, ignore_paths: list[str]
) -> list[LocaleSuite]:
    suites: list[LocaleSuite] = []
    for dirpath, dirnames, filenames in os.walk(repo_root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        cur = Path(dirpath)
        rel_dir = cur.relative_to(repo_root).as_posix()
        if _is_ignored(rel_dir, ignore_paths):
            dirnames[:] = []
            continue
        if "app_localizations.dart" in filenames:
            fp = cur / "app_localizations.dart"
            locales = _parse_dart_locale_map(
                fp.read_text(encoding="utf-8", errors="replace")
            )
            if locales:
                suites.append(
                    LocaleSuite(
                        name=fp.relative_to(repo_root).as_posix(),
                        kind="flutter_dart",
                        root=cur,
                        locales=locales,
                        file_map=dict.fromkeys(locales, fp),
                    )
                )
        arbs = sorted(f for f in filenames if f.endswith(".arb"))
        if arbs:
            suite = LocaleSuite(name=f"arb:{rel_dir}", kind="flutter_dart", root=cur)
            for af in arbs:
                m = re.search(r"_([a-z]{2,3}(?:_[A-Z]{2})?)\.arb$", af)
                if not m:
                    continue
                fp = cur / af
                data, err = _load_structured(fp)
                if err:
                    suite.parse_issues.append(
                        Issue(
                            "error",
                            suite.name,
                            fp.relative_to(repo_root).as_posix(),
                            err,
                        )
                    )
                    continue
                if isinstance(data, dict):
                    suite.locales[_normalize_lang(m.group(1))] = {
                        k: str(v)
                        for k, v in data.items()
                        if not k.startswith("@") and isinstance(v, str)
                    }
                    suite.file_map[_normalize_lang(m.group(1))] = fp
            if suite.locales:
                suites.append(suite)
    return suites

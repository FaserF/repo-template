#!/usr/bin/env python3
"""Format-agnostic i18n suite discovery and parsers for FaserF repositories.

Supports:
- Android & Compose Desktop XML (res/values{,-lang}/strings.xml, resources/i18n/values{,-lang}/strings.xml)
- Home Assistant Integrations (custom_components/<domain>/strings.json + translations/*.json)
- Home Assistant Add-ons (<addon>/config.{yaml,json} schema + translations/*.{yaml,json})
- Web / Python / TS JSON & YAML locales (i18n/, locales/, assets/lang/, lang/)
- Flutter / Dart (app_localizations.dart localizedValues map, *.arb)
"""

from __future__ import annotations

import json
import os
import re
import xml.etree.ElementTree as ET
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any

try:
    import yaml
except ImportError:  # pragma: no cover - optional when only JSON/XML repos run
    yaml = None  # type: ignore[assignment]

SKIP_DIRS = frozenset(
    {
        ".git",
        ".venv",
        "venv",
        ".mypy_cache",
        ".pytest_cache",
        ".dart_tool",
        "__pycache__",
        "node_modules",
        "dist",
        "build",
        ".gradle",
        "target",
        "coverage",
        "bin",
        "obj",
        ".astro",
        "Pods",
    }
)

LANG_FILE_RE = re.compile(r"^([a-z]{2,3}(?:[-_][A-Za-z0-9]{2,8})?)\.(json|ya?ml)$")
VALUES_DIR_RE = re.compile(r"^values(?:-([a-z]{2,3}(?:-r[A-Z]{2})?))?$")
DUPLICATE_XML_NAME_RE = re.compile(r"<(?:string|plurals)\b[^>]*\bname=\"([^\"]+)\"")
UNESCAPED_APOS_RE = re.compile(r"(?<!\\)'")
POS_FMT_RE = re.compile(r"%(?:\d+\$)?[-+#0 ]*(?:\d+)?(?:\.\d+)?[sdfxXoebBcCgGaAhH]")
UNPOS_MULTI_RE = re.compile(
    r"(?<!%)(?:%%)*%(?!\d+\$)(?!%)[-+#0 ]*(?:\d+)?(?:\.\d+)?[sdf]"
)


@dataclass
class Issue:
    severity: str  # "error" | "warning"
    suite: str
    file: str
    message: str


@dataclass
class LocaleSuite:
    name: str
    kind: str  # android_xml | desktop_xml | ha_integration | ha_addon | json_yaml | flutter_dart
    root: Path
    locales: dict[str, dict[str, str]] = field(default_factory=dict)
    non_translatable: set[str] = field(default_factory=set)
    file_map: dict[str, Path] = field(default_factory=dict)
    required_keys: set[str] = field(default_factory=set)
    parse_issues: list[Issue] = field(default_factory=list)
    default_informal_de: str = "warn"
    source_keys: dict[str, str] = field(
        default_factory=dict
    )  # optional extra e.g. strings.json


def _is_ignored(rel: str, ignore_paths: list[str]) -> bool:
    norm = rel.replace("\\", "/").lstrip("./")
    for pat in ignore_paths:
        p = pat.replace("\\", "/").strip("/")
        if not p:
            continue
        if norm == p or norm.startswith(p + "/") or f"/{p}/" in f"/{norm}/":
            return True
    return False


def _flatten_dict(data: Any, prefix: str = "") -> dict[str, str]:
    out: dict[str, str] = {}
    if not isinstance(data, dict):
        return out
    for k, v in data.items():
        key_str = str(k).strip()
        full = f"{prefix}.{key_str}" if prefix else key_str
        if isinstance(v, dict):
            out.update(_flatten_dict(v, full))
        elif isinstance(v, str):
            out[full] = v
        elif v is None:
            out[full] = ""
        elif isinstance(v, list):
            for idx, item in enumerate(v):
                if isinstance(item, str):
                    out[f"{full}[{idx}]"] = item
                elif isinstance(item, dict):
                    out.update(_flatten_dict(item, f"{full}[{idx}]"))
        else:
            out[full] = str(v)
    return out


def _normalize_lang(raw: str) -> str:
    return raw.replace("-r", "-").replace("_", "-").lower()


def _load_structured(path: Path) -> tuple[Any, str | None]:
    ext = path.suffix.lower()
    try:
        text = path.read_text(encoding="utf-8")
    except UnicodeDecodeError as exc:
        return None, f"Invalid UTF-8: {exc}"
    except OSError as exc:
        return None, f"Read error: {exc}"
    try:
        if ext == ".json":
            return json.loads(text), None
        if ext in (".yaml", ".yml"):
            if yaml is None:
                return None, "PyYAML not installed; cannot parse YAML"
            return yaml.safe_load(text), None
    except Exception as exc:
        return None, f"Parse error: {exc}"
    return None, f"Unsupported extension: {ext}"


def _android_text(elem: ET.Element) -> str:
    parts = [elem.text or ""]
    for child in elem:
        parts.append(ET.tostring(child, encoding="unicode"))
    return "".join(parts)


def _check_android_value(raw: str, key: str, rel: str, suite_name: str) -> list[Issue]:
    issues: list[Issue] = []
    stripped = raw.strip()
    is_quoted = len(stripped) >= 2 and stripped[0] == '"' and stripped[-1] == '"'
    if not is_quoted and UNESCAPED_APOS_RE.search(stripped):
        issues.append(
            Issue(
                "error",
                suite_name,
                rel,
                f"Key '{key}': unescaped apostrophe (use \\' or double quotes)",
            )
        )
    unpos = UNPOS_MULTI_RE.findall(stripped)
    if len(unpos) > 1:
        issues.append(
            Issue(
                "error",
                suite_name,
                rel,
                f"Key '{key}': multiple non-positional format specifiers {unpos} (use %1$s, %2$d)",
            )
        )
    return issues


def _parse_android_xml(
    path: Path, repo_root: Path, suite_name: str
) -> tuple[dict[str, str], set[str], list[Issue]]:
    rel = path.relative_to(repo_root).as_posix()
    issues: list[Issue] = []
    values: dict[str, str] = {}
    non_trans: set[str] = set()
    try:
        text = path.read_text(encoding="utf-8")
    except (UnicodeDecodeError, OSError) as exc:
        return (
            {},
            set(),
            [Issue("error", suite_name, rel, f"Failed to read XML: {exc}")],
        )

    seen_names: set[str] = set()
    for match in DUPLICATE_XML_NAME_RE.finditer(text):
        nm = match.group(1)
        if nm in seen_names:
            issues.append(
                Issue("error", suite_name, rel, f"Duplicate XML resource name '{nm}'")
            )
        seen_names.add(nm)

    try:
        root = ET.fromstring(text)
    except ET.ParseError as exc:
        return {}, set(), [Issue("error", suite_name, rel, f"XML parse error: {exc}")]

    for elem in root:
        if elem.tag == "string":
            name = elem.attrib.get("name", "").strip()
            if not name:
                continue
            val = _android_text(elem)
            if elem.attrib.get("translatable", "true").lower() == "false":
                non_trans.add(name)
            values[name] = val
            issues.extend(_check_android_value(val, name, rel, suite_name))
        elif elem.tag == "plurals":
            name = elem.attrib.get("name", "").strip()
            if not name:
                continue
            trans = elem.attrib.get("translatable", "true").lower() != "false"
            for item in elem.findall("item"):
                qty = item.attrib.get("quantity", "other")
                pkey = f"{name}[{qty}]"
                val = _android_text(item)
                if not trans:
                    non_trans.add(pkey)
                values[pkey] = val
                issues.extend(_check_android_value(val, pkey, rel, suite_name))
    return values, non_trans, issues


def _discover_xml_suites(repo_root: Path, ignore_paths: list[str]) -> list[LocaleSuite]:
    suites: list[LocaleSuite] = []
    seen_roots: set[Path] = set()
    for dirpath, dirnames, filenames in os.walk(repo_root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        cur = Path(dirpath)
        rel_dir = cur.relative_to(repo_root).as_posix()
        if _is_ignored(rel_dir, ignore_paths):
            dirnames[:] = []
            continue
        if "strings.xml" not in filenames:
            continue
        m = VALUES_DIR_RE.match(cur.name)
        if not m:
            continue
        parent = cur.parent
        is_desktop = parent.name == "i18n" and parent.parent.name == "resources"
        is_android = parent.name == "res"
        if not (is_android or is_desktop) or parent in seen_roots:
            continue
        seen_roots.add(parent)
        kind = "desktop_xml" if is_desktop else "android_xml"
        suite_name = parent.relative_to(repo_root).as_posix()
        suite = LocaleSuite(
            name=suite_name, kind=kind, root=parent, default_informal_de="warn"
        )
        for sib in sorted(parent.iterdir()):
            if not sib.is_dir():
                continue
            sm = VALUES_DIR_RE.match(sib.name)
            xml_file = sib / "strings.xml"
            if not sm or not xml_file.is_file():
                continue
            lang = "en" if sm.group(1) is None else _normalize_lang(sm.group(1))
            vals, non_trans, errs = _parse_android_xml(xml_file, repo_root, suite_name)
            suite.locales[lang] = vals
            suite.file_map[lang] = xml_file
            if lang == "en":
                suite.non_translatable.update(non_trans)
            suite.parse_issues.extend(errs)
        suites.append(suite)
    return suites


def _discover_ha_integrations(
    repo_root: Path, ignore_paths: list[str]
) -> list[LocaleSuite]:
    suites: list[LocaleSuite] = []
    cc_dir = repo_root / "custom_components"
    if not cc_dir.is_dir():
        return suites
    for comp in sorted(cc_dir.iterdir()):
        if not comp.is_dir() or comp.name in SKIP_DIRS:
            continue
        rel = comp.relative_to(repo_root).as_posix()
        if _is_ignored(rel, ignore_paths):
            continue
        strings_file = comp / "strings.json"
        trans_dir = comp / "translations"
        if not strings_file.is_file() and not trans_dir.is_dir():
            continue
        suite = LocaleSuite(name=f"ha:{comp.name}", kind="ha_integration", root=comp)
        if strings_file.is_file():
            data, err = _load_structured(strings_file)
            if err:
                suite.parse_issues.append(
                    Issue(
                        "error",
                        suite.name,
                        strings_file.relative_to(repo_root).as_posix(),
                        err,
                    )
                )
            elif isinstance(data, dict):
                suite.source_keys = _flatten_dict(data)
                suite.file_map["strings"] = strings_file
            else:
                suite.parse_issues.append(
                    Issue(
                        "error",
                        suite.name,
                        strings_file.relative_to(repo_root).as_posix(),
                        "Root must be a JSON object",
                    )
                )
        if trans_dir.is_dir():
            for tf in sorted(trans_dir.iterdir()):
                if not tf.is_file():
                    continue
                lm = LANG_FILE_RE.match(tf.name)
                if not lm or lm.group(2) != "json":
                    continue
                lang = _normalize_lang(lm.group(1))
                data, err = _load_structured(tf)
                if err:
                    suite.parse_issues.append(
                        Issue(
                            "error",
                            suite.name,
                            tf.relative_to(repo_root).as_posix(),
                            err,
                        )
                    )
                    continue
                if not isinstance(data, dict):
                    suite.parse_issues.append(
                        Issue(
                            "error",
                            suite.name,
                            tf.relative_to(repo_root).as_posix(),
                            "Root must be a JSON object",
                        )
                    )
                    continue
                suite.locales[lang] = _flatten_dict(data)
                suite.file_map[lang] = tf
        suites.append(suite)
    return suites


def _extract_addon_schema_keys(schema: Any, prefix: str = "") -> set[str]:
    keys: set[str] = set()
    if isinstance(schema, list):
        for item in schema:
            if isinstance(item, dict):
                keys.update(_extract_addon_schema_keys(item, prefix))
        return keys
    if not isinstance(schema, dict):
        return keys
    for key, val in schema.items():
        full = f"{prefix}:{key}" if prefix else str(key)
        keys.add(full)
        if isinstance(val, dict):
            keys.update(_extract_addon_schema_keys(val, full))
        elif isinstance(val, list) and val and isinstance(val[0], dict):
            keys.update(_extract_addon_schema_keys(val[0], full))
    return keys


def _find_addon_entry(conf: dict[str, Any], full_key: str) -> dict[str, Any] | None:
    parts = full_key.split(":")
    cur: Any = conf
    ok = True
    for part in parts:
        if isinstance(cur, dict) and part in cur:
            cur = cur[part]
        else:
            ok = False
            break
    if ok and isinstance(cur, dict) and ("name" in cur or "description" in cur):
        return cur
    for candidate in (full_key.replace(":", "."), full_key, parts[-1]):
        if candidate in conf and isinstance(conf[candidate], dict):
            return conf[candidate]
    return None


def _discover_ha_addons(repo_root: Path, ignore_paths: list[str]) -> list[LocaleSuite]:
    suites: list[LocaleSuite] = []
    if (repo_root / "custom_components").is_dir():
        return suites
    candidates = (
        [repo_root]
        if any(
            (repo_root / n).is_file()
            for n in ("config.yaml", "config.yml", "config.json")
        )
        and (repo_root / "translations").is_dir()
        else [
            c
            for c in sorted(repo_root.iterdir())
            if c.is_dir() and not c.name.startswith(".") and c.name not in SKIP_DIRS
        ]
    )
    for child in candidates:
        rel = "." if child == repo_root else child.relative_to(repo_root).as_posix()
        if rel != "." and _is_ignored(rel, ignore_paths):
            continue
        cfg_file = next(
            (
                child / n
                for n in ("config.yaml", "config.yml", "config.json")
                if (child / n).is_file()
            ),
            None,
        )
        trans_dir = child / "translations"
        if cfg_file is None or not trans_dir.is_dir():
            continue
        cfg_data, cfg_err = _load_structured(cfg_file)
        if cfg_err or not isinstance(cfg_data, dict):
            continue
        schema_keys = _extract_addon_schema_keys(cfg_data.get("schema", {}))
        if not schema_keys:
            continue
        suite = LocaleSuite(
            name=f"addon:{child.name}",
            kind="ha_addon",
            root=child,
            default_informal_de="error",
        )
        for tf in sorted(trans_dir.iterdir()):
            lm = LANG_FILE_RE.match(tf.name)
            if not lm:
                continue
            lang = _normalize_lang(lm.group(1))
            data, err = _load_structured(tf)
            if err:
                suite.parse_issues.append(
                    Issue(
                        "error", suite.name, tf.relative_to(repo_root).as_posix(), err
                    )
                )
                continue
            if not isinstance(data, dict) or not isinstance(
                data.get("configuration"), dict
            ):
                suite.parse_issues.append(
                    Issue(
                        "error",
                        suite.name,
                        tf.relative_to(repo_root).as_posix(),
                        "Missing 'configuration' mapping",
                    )
                )
                continue
            conf = data["configuration"]
            suite.file_map[lang] = tf
            suite.locales[lang] = _flatten_dict(data)
            for sk in sorted(schema_keys):
                entry = _find_addon_entry(conf, sk)
                if entry is None:
                    suite.parse_issues.append(
                        Issue(
                            "error",
                            suite.name,
                            tf.relative_to(repo_root).as_posix(),
                            f"Missing configuration translation for '{sk}'",
                        )
                    )
                else:
                    for field_name in ("name", "description"):
                        if (
                            field_name in entry
                            and not str(entry[field_name] or "").strip()
                        ):
                            suite.parse_issues.append(
                                Issue(
                                    "error",
                                    suite.name,
                                    tf.relative_to(repo_root).as_posix(),
                                    f"Empty '{field_name}' for '{sk}'",
                                )
                            )
        suites.append(suite)
    return suites


def _discover_json_yaml_suites(
    repo_root: Path, ignore_paths: list[str], covered_dirs: set[Path]
) -> list[LocaleSuite]:
    suites: list[LocaleSuite] = []
    locale_dir_names = {"i18n", "locales", "lang", "translations"}
    for dirpath, dirnames, filenames in os.walk(repo_root):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        cur = Path(dirpath)
        rel_dir = cur.relative_to(repo_root).as_posix()
        if _is_ignored(rel_dir, ignore_paths):
            dirnames[:] = []
            continue
        if "custom_components" in cur.parts or cur in covered_dirs:
            continue
        if cur.name.lower() not in locale_dir_names:
            continue
        lang_files = [(f, LANG_FILE_RE.match(f)) for f in sorted(filenames)]
        lang_files = [(f, m) for f, m in lang_files if m is not None]
        if len(lang_files) < 2:
            continue
        suite = LocaleSuite(name=rel_dir, kind="json_yaml", root=cur)
        for fname, m in lang_files:
            assert m is not None
            lang = _normalize_lang(m.group(1))
            fp = cur / fname
            data, err = _load_structured(fp)
            if err:
                suite.parse_issues.append(
                    Issue(
                        "error", suite.name, fp.relative_to(repo_root).as_posix(), err
                    )
                )
                continue
            if not isinstance(data, dict):
                suite.parse_issues.append(
                    Issue(
                        "error",
                        suite.name,
                        fp.relative_to(repo_root).as_posix(),
                        "Root must be an object",
                    )
                )
                continue
            suite.locales[lang] = _flatten_dict(data)
            suite.file_map[lang] = fp
        suites.append(suite)
    return suites


def discover_suites(repo_root: Path, config: dict[str, Any]) -> list[LocaleSuite]:
    ignore_paths = list(config.get("ignore_paths", []))
    suites: list[LocaleSuite] = []
    suites.extend(_discover_xml_suites(repo_root, ignore_paths))
    suites.extend(_discover_ha_integrations(repo_root, ignore_paths))
    addon_suites = _discover_ha_addons(repo_root, ignore_paths)
    suites.extend(addon_suites)
    covered = {s.root / "translations" for s in addon_suites}
    suites.extend(_discover_json_yaml_suites(repo_root, ignore_paths, covered))
    return suites

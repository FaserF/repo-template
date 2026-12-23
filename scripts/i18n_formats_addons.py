"""Home Assistant add-on locale discovery helpers for scripts/i18n_formats.py."""

from __future__ import annotations

from pathlib import Path
from typing import TYPE_CHECKING, Any

from i18n_formats import LANG_FILE_RE, _flatten_dict, _normalize_lang

__version__ = "1.0.0"

if TYPE_CHECKING:
    from i18n_formats import Issue, LocaleSuite

import re

LANG_FILE_RE = re.compile(r"^([a-z]{2,3}(?:[-_][A-Za-z0-9]{2,4})?)\.(?:json|ya?ml)$")


def _normalize_lang(raw: str) -> str:
    return raw.replace("_", "-").lower()


def _flatten_dict(data: Any, prefix: str = "") -> dict[str, str]:
    out: dict[str, str] = {}
    if isinstance(data, dict):
        for k, v in data.items():
            key = f"{prefix}.{k}" if prefix else str(k)
            out.update(_flatten_dict(v, key))
    elif isinstance(data, list):
        for i, v in enumerate(data):
            key = f"{prefix}[{i}]"
            out.update(_flatten_dict(v, key))
    elif isinstance(data, (str, int, float, bool)) or data is None:
        out[prefix] = "" if data is None else str(data)
    return out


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


def _discover_ha_addons(
    repo_root: Path,
    ignore_paths: list[str],
    *,
    issue_cls: type[Issue],
    suite_cls: type[LocaleSuite],
    is_ignored: Any,
    load_structured: Any,
    skip_dirs: set[str],
) -> list[LocaleSuite]:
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
            if c.is_dir() and not c.name.startswith(".") and c.name not in skip_dirs
        ]
    )
    for child in candidates:
        rel = "." if child == repo_root else child.relative_to(repo_root).as_posix()
        if rel != "." and is_ignored(rel, ignore_paths):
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
        cfg_data, cfg_err = load_structured(cfg_file)
        if cfg_err or not isinstance(cfg_data, dict):
            continue
        schema_keys = _extract_addon_schema_keys(cfg_data.get("schema", {}))
        if not schema_keys:
            continue
        suite = suite_cls(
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
            data, err = load_structured(tf)
            if err:
                suite.parse_issues.append(
                    issue_cls(
                        "error", suite.name, tf.relative_to(repo_root).as_posix(), err
                    )
                )
                continue
            if not isinstance(data, dict) or not isinstance(
                data.get("configuration"), dict
            ):
                suite.parse_issues.append(
                    issue_cls(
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
                        issue_cls(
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
                                issue_cls(
                                    "error",
                                    suite.name,
                                    tf.relative_to(repo_root).as_posix(),
                                    f"Empty '{field_name}' for '{sk}'",
                                )
                            )
        suites.append(suite)
    return suites

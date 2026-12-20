"""v5 frontend codemod for downstream repositories.

Applies idempotent migrations during template sync:
  - ``data-theme`` attribute -> ``data-faserf-theme`` in HTML/TS/JS/CSS/Astro
  - Legacy theme ids ``glass`` -> ``dark`` and ``minimal`` -> ``light`` in theme refs
  - Internal ``@faserf/*`` dependency ranges ``^2``/``^3``/``^4`` -> ``^5.0.0``
  - Replaces copied ``frontend/shared/...`` kit imports with ``@faserf/ha-ui`` package
    imports when ``frontend.package_mode: true`` (or ``frontend.mode: package``) is set.
"""

from __future__ import annotations

import json
import re
from pathlib import Path
from typing import Any

from .models import ChangeEntry, SyncChangeSet

IGNORED_DIRS = frozenset(
    {
        ".git",
        "node_modules",
        "dist",
        "build",
        ".venv",
        ".venv314",
        "__pycache__",
        ".astro",
        "shared",
        ".shared",
    }
)
CODE_SUFFIXES = frozenset(
    {".ts", ".tsx", ".js", ".jsx", ".mjs", ".css", ".astro", ".html"}
)
DEP_SECTIONS = (
    "dependencies",
    "devDependencies",
    "peerDependencies",
    "optionalDependencies",
)

_DATA_THEME_RE = re.compile(r"\bdata-theme\b")
_THEME_GLASS_ATTR_RE = re.compile(r'(data-faserf-theme\s*=\s*["\'])glass(["\'])')
_THEME_MINIMAL_ATTR_RE = re.compile(r'(data-faserf-theme\s*=\s*["\'])minimal(["\'])')
_THEME_ID_MAP_RE = re.compile(
    r"""(["'])(glass|minimal)\1(?=\s*[,\]\)\}]|\s*;\s*|\s*$)"""
)
_FASERF_OLD_RANGE_RE = re.compile(r"^\^[234](?:\.\d+){0,2}$")
_SHARED_KIT_IMPORT_RE = re.compile(
    r"""(from\s+["'])(?:\.\.?/)+(?:frontend/)?shared/(?:ha-ui/)?(?:ha-panel-shell|index|tokens\.css)(?:\.ts|\.js)?(["'])"""
)
_TARGET_FASERF_RANGE = "^5.0.0"


def _iter_source_files(root: Path) -> list[Path]:
    found: list[Path] = []
    for path in root.rglob("*"):
        if not path.is_file() or path.suffix not in CODE_SUFFIXES:
            continue
        if any(part in IGNORED_DIRS for part in path.relative_to(root).parts):
            continue
        found.append(path)
    return found


def _codemod_package_json(
    pkg_path: Path, clone_path: Path, changes: SyncChangeSet
) -> None:
    try:
        data = json.loads(pkg_path.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError):
        return
    if not isinstance(data, dict):
        return

    updated: list[str] = []
    for section in DEP_SECTIONS:
        deps = data.get(section)
        if not isinstance(deps, dict):
            continue
        for dep_name, spec in list(deps.items()):
            if not dep_name.startswith("@faserf/") or not isinstance(spec, str):
                continue
            if _FASERF_OLD_RANGE_RE.match(spec.strip()):
                deps[dep_name] = _TARGET_FASERF_RANGE
                updated.append(f"{dep_name}: {spec} -> {_TARGET_FASERF_RANGE}")

    if not updated:
        return
    pkg_path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    rel = pkg_path.relative_to(clone_path).as_posix()
    changes.configs.append(
        ChangeEntry(
            name=rel,
            action="updated",
            note="v5 codemod: bumped " + ", ".join(updated),
        )
    )


def _rewrite_source_text(text: str, package_mode: bool) -> tuple[str, list[str]]:
    notes: list[str] = []
    new_text = text

    if _DATA_THEME_RE.search(new_text):
        new_text = _DATA_THEME_RE.sub("data-faserf-theme", new_text)
        notes.append("data-theme -> data-faserf-theme")

    after_glass = _THEME_GLASS_ATTR_RE.sub(r"\1dark\2", new_text)
    after_minimal = _THEME_MINIMAL_ATTR_RE.sub(r"\1light\2", after_glass)
    if after_minimal != new_text:
        new_text = after_minimal
        notes.append("theme ids glass->dark / minimal->light")

    if "faserf-theme" in new_text or "data-faserf-theme" in new_text:
        replaced_ids = _THEME_ID_MAP_RE.sub(
            lambda m: (
                f"{m.group(1)}{'dark' if m.group(2) == 'glass' else 'light'}{m.group(1)}"
            ),
            new_text,
        )
        if replaced_ids != new_text:
            new_text = replaced_ids
            if "theme ids glass->dark / minimal->light" not in notes:
                notes.append("theme ids glass->dark / minimal->light")

    if package_mode:
        replaced_imports = _SHARED_KIT_IMPORT_RE.sub(r"\1@faserf/ha-ui\2", new_text)
        if replaced_imports != new_text:
            new_text = replaced_imports
            notes.append("frontend/shared import -> @faserf/ha-ui")

    return new_text, notes


def apply_v5_frontend_codemod(
    clone_path: Path,
    repo_cfg: dict[str, Any],
    changes: SyncChangeSet,
) -> int:
    """Run v5 frontend renames across a cloned repo. Returns count of modified files."""
    raw_fe = repo_cfg.get("frontend")
    fe: dict[str, Any] = raw_fe if isinstance(raw_fe, dict) else {}
    package_mode = bool(fe.get("package_mode") is True or fe.get("mode") == "package")

    modified = 0
    for pkg in sorted(clone_path.rglob("package.json")):
        if any(part in IGNORED_DIRS for part in pkg.relative_to(clone_path).parts):
            continue
        before = len(changes.configs)
        _codemod_package_json(pkg, clone_path, changes)
        if len(changes.configs) > before:
            modified += 1

    for src in _iter_source_files(clone_path):
        try:
            text = src.read_text(encoding="utf-8")
        except (OSError, UnicodeDecodeError):
            continue
        new_text, notes = _rewrite_source_text(text, package_mode=package_mode)
        if new_text == text:
            continue
        src.write_text(new_text, encoding="utf-8")
        modified += 1
        rel = src.relative_to(clone_path).as_posix()
        changes.configs.append(
            ChangeEntry(
                name=rel,
                action="updated",
                note="v5 codemod: " + ", ".join(notes),
            )
        )

    return modified

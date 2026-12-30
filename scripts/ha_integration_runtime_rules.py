#!/usr/bin/env python3
"""AST-based runtime safety rules for Home Assistant custom integrations.

Imported by ``scripts/check_ha_integration.py`` so that file stays <= 500 lines.
Checks:
  1. ``MediaPlayerState.STANDBY`` (removed/non-existent HA enum attribute -> AttributeError).
  2. ``UpdateEntity`` subclasses calling ``async_track_time_interval`` without
     ``_attr_should_poll = False`` or defining ``def should_poll`` (causes >10s warnings).
"""

from __future__ import annotations

import ast
from pathlib import Path

__version__ = "12.6.10"


def _is_update_entity_base(base: ast.expr) -> bool:
    if isinstance(base, ast.Name):
        return base.id == "UpdateEntity"
    if isinstance(base, ast.Attribute):
        return base.attr == "UpdateEntity"
    return False


def _class_disables_polling(cls: ast.ClassDef) -> bool:
    for stmt in cls.body:
        if isinstance(stmt, ast.Assign):
            for target in stmt.targets:
                if (
                    isinstance(target, ast.Name)
                    and target.id == "_attr_should_poll"
                    and isinstance(stmt.value, ast.Constant)
                    and stmt.value.value is False
                ):
                    return True
        if isinstance(stmt, ast.AnnAssign):
            if (
                isinstance(stmt.target, ast.Name)
                and stmt.target.id == "_attr_should_poll"
                and isinstance(stmt.value, ast.Constant)
                and stmt.value.value is False
            ):
                return True
        if isinstance(stmt, (ast.FunctionDef, ast.AsyncFunctionDef)) and stmt.name == "should_poll":
            return True
    return False


def _class_uses_interval_tracking(cls: ast.ClassDef) -> bool:
    for node in ast.walk(cls):
        if isinstance(node, ast.Call):
            if isinstance(node.func, ast.Name) and node.func.id == "async_track_time_interval":
                return True
            if isinstance(node.func, ast.Attribute) and node.func.attr == "async_track_time_interval":
                return True
    return False


def check_ha_runtime_rules(comp_dir: Path, repo_root: Path) -> list[str]:
    """Scan ``comp_dir/*.py`` for HA runtime bugs that static linters miss."""
    errors: list[str] = []
    for py_path in sorted(comp_dir.rglob("*.py")):
        if "__pycache__" in py_path.parts:
            continue
        try:
            text = py_path.read_text(encoding="utf-8")
            tree = ast.parse(text, filename=str(py_path))
        except (OSError, SyntaxError):
            continue
        rel = py_path.relative_to(repo_root).as_posix()
        for node in ast.walk(tree):
            if (
                isinstance(node, ast.Attribute)
                and node.attr == "STANDBY"
                and isinstance(node.value, ast.Name)
                and node.value.id == "MediaPlayerState"
            ):
                errors.append(
                    f"{rel}:{node.lineno}: [removed-ha-enum] MediaPlayerState.STANDBY does not exist "
                    "in Home Assistant; use MediaPlayerState.OFF"
                )
            elif (
                isinstance(node, ast.ClassDef)
                and any(_is_update_entity_base(b) for b in node.bases)
                and _class_uses_interval_tracking(node)
                and not _class_disables_polling(node)
            ):
                errors.append(
                    f"{rel}:{node.lineno}: [update-entity-double-poll] {node.name} schedules "
                    "async_track_time_interval without _attr_should_poll = False"
                )
    return errors

#!/usr/bin/env python3
"""Validate Home Assistant custom integration metadata, repairs, diagnostics, and PII hygiene."""

from __future__ import annotations

import argparse
import ast
import json
import re
import sys
from pathlib import Path
from typing import Any

__version__ = "12.0.3"

_PII_NAME_RES = (
    re.compile(r"(?i)[a-z0-9._%+-]+@[a-z0-9.-]+\.[a-z]{2,}"),
    re.compile(r"(?i)\b(?:[a-z0-9-]+\.)+tail" + r"net\.[a-z0-9.-]+\b"),
    re.compile(
        r"\b(?:" + "10" + r"\.\d{1,3}|" + "172" + r"\.(?:1[6-9]|2\d|3[01])|"
        + "192" + r"\.168|" + "100" + r"\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7]))\.\d{1,3}\.\d{1,3}\b"
    ),
    re.compile(r"(?i)\b(?:01[567]\d{7,}|49\d{9,})\b"),
    re.compile(r"(?i)\b[a-zäöüß]+(?:strasse|straße|platz|allee|gasse)\s+\d+[a-z]?\b"),
)


def _check_hacs_json(repo_root: Path, domain: str) -> list[str]:
    """Validate hacs.json has no duplicate keys, zip_release=true, and matching filename."""
    errors: list[str] = []
    hacs_path = repo_root / "hacs.json"
    if not hacs_path.is_file():
        errors.append("hacs.json: missing file")
        return errors

    duplicates: list[str] = []

    def _no_dup_hook(pairs: list[tuple[str, Any]]) -> dict[str, Any]:
        out: dict[str, Any] = {}
        for key, val in pairs:
            if key in out:
                duplicates.append(key)
            out[key] = val
        return out

    try:
        data = json.loads(
            hacs_path.read_text(encoding="utf-8"),
            object_pairs_hook=_no_dup_hook,
        )
    except (OSError, ValueError) as exc:
        errors.append(f"hacs.json: invalid JSON ({exc})")
        return errors

    if not isinstance(data, dict):
        errors.append("hacs.json: root must be a JSON object")
        return errors
    if duplicates:
        errors.append(f"hacs.json: duplicate key(s) detected: {', '.join(sorted(set(duplicates)))}")
    if data.get("zip_release") is not True:
        errors.append("hacs.json: zip_release must be true")
    expected_filename = f"{domain}.zip"
    if data.get("filename") != expected_filename:
        errors.append(
            f"hacs.json: filename must be {expected_filename!r} (got {data.get('filename')!r})"
        )
    return errors


def _check_repairs_py(comp_dir: Path, rel_prefix: str) -> list[str]:
    """Verify repairs.py handles restart_required_* issues."""
    repairs_path = comp_dir / "repairs.py"
    needs_repairs = (comp_dir / "self_update_base.py").is_file() or (
        comp_dir / "update_base.py"
    ).is_file()
    if not repairs_path.is_file():
        if needs_repairs:
            return [f"{rel_prefix}/repairs.py: missing restart_required_* repair handler"]
        return []
    text = repairs_path.read_text(encoding="utf-8", errors="ignore")
    if "restart_required_" not in text and "restart_required" not in text:
        return [f"{rel_prefix}/repairs.py: does not handle restart_required_* issues"]
    return []


def _check_diagnostics_py(comp_dir: Path, rel_prefix: str) -> list[str]:
    """Verify diagnostics.py uses async_redact_data."""
    diag_path = comp_dir / "diagnostics.py"
    if not diag_path.is_file():
        return []
    text = diag_path.read_text(encoding="utf-8", errors="ignore")
    if "async_redact_data" not in text:
        return [f"{rel_prefix}/diagnostics.py: must redact sensitive data with async_redact_data"]
    return []


def _literal_contains_pii(value: str) -> bool:
    lower = value.lower()
    if any(tok in lower for tok in ("example.com", "placeholder", "dummy")):
        return False
    return any(pat.search(value) for pat in _PII_NAME_RES)


def _check_device_info_pii(comp_dir: Path, repo_root: Path) -> list[str]:
    """Scan Python files under comp_dir for literal PII in DeviceInfo(name=...)."""
    errors: list[str] = []
    for py_path in sorted(comp_dir.rglob("*.py")):
        if "__pycache__" in py_path.parts:
            continue
        rel = py_path.relative_to(repo_root).as_posix()
        try:
            source = py_path.read_text(encoding="utf-8")
            tree = ast.parse(source, filename=rel)
        except (OSError, UnicodeDecodeError, SyntaxError):
            continue
        for node in ast.walk(tree):
            if isinstance(node, ast.Call):
                func = node.func
                func_name = (
                    func.id
                    if isinstance(func, ast.Name)
                    else func.attr
                    if isinstance(func, ast.Attribute)
                    else ""
                )
                if func_name != "DeviceInfo":
                    continue
                for kw in node.keywords:
                    if (
                        kw.arg == "name"
                        and isinstance(kw.value, ast.Constant)
                        and isinstance(kw.value.value, str)
                        and _literal_contains_pii(kw.value.value)
                    ):
                        errors.append(
                            f"{rel}:{kw.value.lineno}: DeviceInfo.name contains potential PII"
                        )
    return errors


def check_ha_integration(repo_root: Path) -> list[str]:
    """Run all static HA integration compliance checks on repo_root."""
    errors: list[str] = []
    cc_dir = repo_root / "custom_components"
    if not cc_dir.is_dir():
        return [f"custom_components directory not found under {repo_root}"]
    comps = [
        d for d in sorted(cc_dir.iterdir()) if d.is_dir() and (d / "manifest.json").is_file()
    ]
    if not comps:
        return ["No custom_components/*/manifest.json found"]

    for comp_dir in comps:
        domain = comp_dir.name
        rel_prefix = comp_dir.relative_to(repo_root).as_posix()
        errors.extend(_check_hacs_json(repo_root, domain))
        errors.extend(_check_repairs_py(comp_dir, rel_prefix))
        errors.extend(_check_diagnostics_py(comp_dir, rel_prefix))
        errors.extend(_check_device_info_pii(comp_dir, repo_root))
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description="HA Integration Compliance Gate")
    parser.add_argument("--repo-root", default=".", help="Path to integration repository root")
    args = parser.parse_args()
    errors = check_ha_integration(Path(args.repo_root).resolve())
    for err in errors:
        print(err)
    if errors:
        print(f"HA integration check failed with {len(errors)} finding(s).")
        return 1
    print("HA integration check passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

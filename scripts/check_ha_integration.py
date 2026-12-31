#!/usr/bin/env python3
"""Validate Home Assistant custom integration metadata, deps, translations, and hygiene."""

from __future__ import annotations

import argparse
import ast
import json
import re
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
try:
    from scripts.ha_integration_runtime_rules import check_ha_runtime_rules
    from scripts.ha_mcp_vendor_sync import check_ha_mcp_vendoring
except ImportError:
    from ha_integration_runtime_rules import check_ha_runtime_rules  # type: ignore[import-not-found,no-redef]
    from ha_mcp_vendor_sync import check_ha_mcp_vendoring  # type: ignore[import-not-found,no-redef]

__version__ = "12.7.2"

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

_TEMPLATE_DEP_MAP: dict[str, str] = {
    "faserf_ha_templates": "faserf-ha-templates",
    "faserf_update_core": "faserf-update-core",
}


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


def _call_name(call: ast.Call) -> str:
    if isinstance(call.func, ast.Name):
        return call.func.id
    if isinstance(call.func, ast.Attribute):
        return call.func.attr
    return ""


def _parse_py(py_path: Path, repo_root: Path) -> tuple[str, ast.AST | None]:
    rel = py_path.relative_to(repo_root).as_posix()
    try:
        source = py_path.read_text(encoding="utf-8")
        return rel, ast.parse(source, filename=rel)
    except (OSError, UnicodeDecodeError, SyntaxError):
        return rel, None


def _check_device_info_pii(comp_dir: Path, repo_root: Path) -> list[str]:
    """Scan Python files under comp_dir for literal PII in DeviceInfo(name=...)."""
    errors: list[str] = []
    for py_path in sorted(comp_dir.rglob("*.py")):
        if "__pycache__" in py_path.parts:
            continue
        rel, tree = _parse_py(py_path, repo_root)
        if tree is None:
            continue
        for node in ast.walk(tree):
            if isinstance(node, ast.Call) and _call_name(node) == "DeviceInfo":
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


def _handler_catches_import_error(handler: ast.ExceptHandler) -> bool:
    if handler.type is None:
        return True
    names: set[str] = set()
    if isinstance(handler.type, ast.Name):
        names.add(handler.type.id)
    elif isinstance(handler.type, ast.Tuple):
        names.update(e.id for e in handler.type.elts if isinstance(e, ast.Name))
    return bool(names & {"ImportError", "ModuleNotFoundError", "Exception"})


def _iter_unguarded_imports(node: ast.stmt | ast.Module, *, guarded: bool = False) -> list[ast.Import | ast.ImportFrom]:
    found: list[ast.Import | ast.ImportFrom] = []
    if isinstance(node, ast.Module):
        for stmt in node.body:
            found.extend(_iter_unguarded_imports(stmt, guarded=guarded))
    elif isinstance(node, (ast.Import, ast.ImportFrom)):
        if not guarded:
            found.append(node)
    elif isinstance(node, ast.Try):
        is_import_guarded = any(_handler_catches_import_error(h) for h in node.handlers)
        has_relative_try_import = any(
            isinstance(s, ast.ImportFrom) and s.level > 0 for s in node.body
        )
        for stmt in node.body:
            found.extend(_iter_unguarded_imports(stmt, guarded=guarded or is_import_guarded))
        for h in node.handlers:
            fallback_guarded = guarded or (
                has_relative_try_import and _handler_catches_import_error(h)
            )
            for stmt in h.body:
                found.extend(_iter_unguarded_imports(stmt, guarded=fallback_guarded))
        for stmt in node.orelse + node.finalbody:
            found.extend(_iter_unguarded_imports(stmt, guarded=guarded))
    elif isinstance(node, ast.If):
        # Skip `if TYPE_CHECKING:` blocks
        test = node.test
        is_tc = (isinstance(test, ast.Name) and test.id == "TYPE_CHECKING") or (
            isinstance(test, ast.Attribute) and test.attr == "TYPE_CHECKING"
        )
        if not is_tc:
            for stmt in node.body + node.orelse:
                found.extend(_iter_unguarded_imports(stmt, guarded=guarded))
    elif hasattr(node, "body") and isinstance(node.body, list):
        for stmt in node.body:
            if isinstance(stmt, ast.stmt):
                found.extend(_iter_unguarded_imports(stmt, guarded=guarded))
    return found


def _check_manifest_template_deps(comp_dir: Path, repo_root: Path) -> list[str]:
    """Fail if unguarded faserf_ha_templates/faserf_update_core imports lack manifest.json requirements."""
    manifest_path = comp_dir / "manifest.json"
    try:
        manifest = json.loads(manifest_path.read_text(encoding="utf-8-sig"))
    except (OSError, ValueError):
        return []
    reqs_blob = " ".join(str(r).lower() for r in (manifest.get("requirements") or []))
    errors: list[str] = []
    for py_path in sorted(comp_dir.rglob("*.py")):
        if "__pycache__" in py_path.parts:
            continue
        rel, tree = _parse_py(py_path, repo_root)
        if tree is None or not isinstance(tree, ast.Module):
            continue
        for imp in _iter_unguarded_imports(tree):
            roots: list[str] = []
            if isinstance(imp, ast.Import):
                roots = [alias.name.split(".")[0] for alias in imp.names]
            elif imp.level == 0 and imp.module:
                roots = [imp.module.split(".")[0]]
            for mod_root in roots:
                pkg = _TEMPLATE_DEP_MAP.get(mod_root)
                if pkg and pkg not in reqs_blob and mod_root not in reqs_blob:
                    errors.append(
                        f"{rel}:{imp.lineno}: unguarded import of '{mod_root}' "
                        f"but '{pkg}' is missing from manifest.json requirements"
                    )
    return errors


def _collect_data_sections(obj: Any, prefix: str = "") -> dict[str, tuple[dict[str, Any], dict[str, Any] | None]]:
    out: dict[str, tuple[dict[str, Any], dict[str, Any] | None]] = {}
    if not isinstance(obj, dict):
        return out
    if "data" in obj and isinstance(obj["data"], dict):
        dd = obj.get("data_description")
        out[prefix or "<root>"] = (obj["data"], dd if isinstance(dd, dict) else None)
    for k, v in obj.items():
        if k in ("data", "data_description"):
            continue
        sub = f"{prefix}.{k}" if prefix else k
        out.update(_collect_data_sections(v, sub))
    return out


def _flatten_str_check(obj: dict[str, Any], section: str, kind: str, rel: str) -> list[str]:
    errors: list[str] = []
    for k, v in obj.items():
        if not isinstance(v, str):
            errors.append(f"{rel}: {section}.{kind}.{k} must be a plain string (got {type(v).__name__})")
    return errors


def _check_translation_schema(
    comp_dir: Path, rel_prefix: str, *, strict_tooltips: bool = True
) -> list[str]:
    """Validate strings.json / en.json / de.json data schemas, tooltip coverage, and parity."""
    candidates = [
        ("strings.json", comp_dir / "strings.json"),
        ("translations/en.json", comp_dir / "translations" / "en.json"),
        ("translations/de.json", comp_dir / "translations" / "de.json"),
    ]
    loaded: dict[str, dict[str, Any]] = {}
    errors: list[str] = []
    for name, path in candidates:
        if not path.is_file():
            continue
        rel = f"{rel_prefix}/{name}"
        try:
            loaded[name] = json.loads(path.read_text(encoding="utf-8"))
        except (OSError, ValueError) as exc:
            errors.append(f"{rel}: invalid JSON ({exc})")

    if not loaded:
        return errors

    sections_by_file: dict[str, dict[str, tuple[dict[str, Any], dict[str, Any] | None]]] = {}
    for name, obj in loaded.items():
        rel = f"{rel_prefix}/{name}"
        secs = _collect_data_sections(obj)
        sections_by_file[name] = secs
        for sec, (data_map, dd_map) in secs.items():
            errors.extend(_flatten_str_check(data_map, sec, "data", rel))
            if dd_map is not None:
                errors.extend(_flatten_str_check(dd_map, sec, "data_description", rel))
                orphans = sorted(set(dd_map) - set(data_map))
                if orphans:
                    errors.append(f"{rel}: {sec}.data_description has orphan key(s): {orphans[:5]}")
                if strict_tooltips:
                    dups = sorted(
                        k for k in set(data_map) & set(dd_map)
                        if isinstance(data_map[k], str) and isinstance(dd_map[k], str)
                        and data_map[k].strip()
                        and data_map[k].strip().lower() == dd_map[k].strip().lower()
                    )
                    if dups:
                        errors.append(
                            f"{rel}: {sec} data_description duplicates data label verbatim for: {dups[:8]}"
                        )
            if strict_tooltips and name == "strings.json":
                dd_keys = set(dd_map or {})
                missing = sorted(set(data_map) - dd_keys)
                if missing:
                    errors.append(
                        f"{rel}: {sec} missing data_description tooltip(s) for: {missing[:8]}"
                    )

    if "strings.json" in sections_by_file:
        base_secs = sections_by_file["strings.json"]
        base_data = {f"{s}::{k}" for s, (dm, _) in base_secs.items() for k in dm}
        base_dd = {f"{s}::{k}" for s, (_, dd) in base_secs.items() for k in (dd or {})}
        for name, secs in sections_by_file.items():
            if name == "strings.json":
                continue
            rel = f"{rel_prefix}/{name}"
            cur_data = {f"{s}::{k}" for s, (dm, _) in secs.items() for k in dm}
            cur_dd = {f"{s}::{k}" for s, (_, dd) in secs.items() for k in (dd or {})}
            if cur_data != base_data:
                diff = sorted(base_data ^ cur_data)
                errors.append(f"{rel}: data key parity mismatch vs strings.json: {diff[:5]}")
            if cur_dd != base_dd:
                diff = sorted(base_dd ^ cur_dd)
                errors.append(f"{rel}: data_description parity mismatch vs strings.json: {diff[:5]}")
    return errors


def _check_pii_migration_wiring(comp_dir: Path, repo_root: Path) -> list[str]:
    """Fail if __init__.py imports async_sanitize_entry_and_registry without calling it."""
    init_path = comp_dir / "__init__.py"
    if not init_path.is_file():
        return []
    rel, tree = _parse_py(init_path, repo_root)
    if tree is None:
        return []
    imported_names: set[str] = set()
    for node in ast.walk(tree):
        if isinstance(node, ast.ImportFrom):
            for alias in node.names:
                if alias.name == "async_sanitize_entry_and_registry":
                    imported_names.add(alias.asname or alias.name)
    if not imported_names:
        return []
    called = any(
        isinstance(n, ast.Call) and _call_name(n) in imported_names for n in ast.walk(tree)
    )
    if not called:
        return [
            f"{rel}: imports async_sanitize_entry_and_registry but never calls it"
        ]
    return []


def _check_blocking_coordinator_add_entities(comp_dir: Path, repo_root: Path) -> list[str]:
    """Fail if a CoordinatorEntity platform passes update_before_add=True to async_add_entities."""
    errors: list[str] = []
    for py_path in sorted(comp_dir.rglob("*.py")):
        if "__pycache__" in py_path.parts:
            continue
        rel, tree = _parse_py(py_path, repo_root)
        if tree is None:
            continue
        has_coord_entity = any(
            isinstance(n, ast.ClassDef)
            and any(
                (isinstance(b, ast.Name) and b.id == "CoordinatorEntity")
                or (isinstance(b, ast.Attribute) and b.attr == "CoordinatorEntity")
                or (isinstance(b, ast.Subscript) and isinstance(b.value, ast.Name) and b.value.id == "CoordinatorEntity")
                for b in n.bases
            )
            for n in ast.walk(tree)
        )
        if not has_coord_entity:
            continue
        for node in ast.walk(tree):
            if isinstance(node, ast.Call) and _call_name(node) == "async_add_entities":
                pos_true = (
                    len(node.args) >= 2
                    and isinstance(node.args[1], ast.Constant)
                    and node.args[1].value is True
                )
                kw_true = any(
                    kw.arg == "update_before_add"
                    and isinstance(kw.value, ast.Constant)
                    and kw.value.value is True
                    for kw in node.keywords
                )
                if pos_true or kw_true:
                    errors.append(
                        f"{rel}:{node.lineno}: async_add_entities(..., update_before_add=True) "
                        "blocks platform setup for CoordinatorEntity"
                    )
    return errors


def _check_self_update_base(comp_dir: Path, repo_root: Path) -> list[str]:
    """Check self_update_base.py for blocking startup refresh and non-None unload lambda."""
    path = comp_dir / "self_update_base.py"
    if not path.is_file():
        return []
    rel, tree = _parse_py(path, repo_root)
    if tree is None:
        return []
    errors: list[str] = []
    for node in ast.walk(tree):
        if isinstance(node, ast.AsyncFunctionDef) and node.name == "async_added_to_hass":
            src = ast.dump(node)
            has_task = "async_create_task" in src
            for sub in ast.walk(node):
                if (
                    isinstance(sub, ast.Await)
                    and isinstance(sub.value, ast.Call)
                    and isinstance(sub.value.func, ast.Attribute)
                    and sub.value.func.attr == "async_update"
                    and not has_task
                ):
                    errors.append(
                        f"{rel}:{sub.lineno}: async_added_to_hass awaits self.async_update() "
                        "without async_create_task (blocks HA startup)"
                    )
        if isinstance(node, ast.Call) and _call_name(node) == "async_on_unload" and node.args:
            arg = node.args[0]
            if isinstance(arg, ast.Lambda) and isinstance(arg.body, ast.Call) and _call_name(arg.body) == "pop":
                errors.append(
                    f"{rel}:{node.lineno}: async_on_unload lambda returns .pop() result "
                    "instead of None"
                )
    upd_path = comp_dir / "update.py"
    if not upd_path.is_file():
        errors.append(
            f"{comp_dir.relative_to(repo_root).as_posix()}/update.py: missing update platform "
            "for self_update_base fallback"
        )
    elif "async_setup_self_update" not in upd_path.read_text(encoding="utf-8", errors="ignore"):
        errors.append(
            f"{upd_path.relative_to(repo_root).as_posix()}: does not call async_setup_self_update"
        )
    for uf in sorted(comp_dir.glob("update*.py")):
        if uf.name in ("update_base.py", "self_update_base.py", "self_update_marketplace.py"):
            continue
        txt = uf.read_text(encoding="utf-8", errors="ignore")
        for pat in ("docker compose pull", "Update it via Komodo", "Update via Docker", "manual updates may be reverted"):
            if pat in txt:
                errors.append(f"{uf.relative_to(repo_root).as_posix()}: contains '{pat}' boilerplate; omit INSTALL & set updatable_via_ha=False instead")
    return errors


def check_ha_integration(repo_root: Path, *, strict_tooltips: bool = True) -> list[str]:
    """Run all static HA integration compliance checks on repo_root."""
    errors: list[str] = []
    cc_dir = repo_root / "custom_components"
    if not cc_dir.is_dir():
        return [f"custom_components directory not found under {repo_root}"]
    comps = [d for d in sorted(cc_dir.iterdir()) if d.is_dir() and (d / "manifest.json").is_file()]
    if not comps:
        return ["No custom_components/*/manifest.json found"]

    for comp_dir in comps:
        domain = comp_dir.name
        rel_prefix = comp_dir.relative_to(repo_root).as_posix()
        errors.extend(_check_hacs_json(repo_root, domain))
        errors.extend(_check_repairs_py(comp_dir, rel_prefix))
        errors.extend(_check_diagnostics_py(comp_dir, rel_prefix))
        errors.extend(_check_device_info_pii(comp_dir, repo_root))
        errors.extend(_check_manifest_template_deps(comp_dir, repo_root))
        errors.extend(
            _check_translation_schema(comp_dir, rel_prefix, strict_tooltips=strict_tooltips)
        )
        errors.extend(_check_pii_migration_wiring(comp_dir, repo_root))
        errors.extend(_check_blocking_coordinator_add_entities(comp_dir, repo_root))
        errors.extend(_check_self_update_base(comp_dir, repo_root))
        errors.extend(check_ha_runtime_rules(comp_dir, repo_root))
        errors.extend(check_ha_mcp_vendoring(comp_dir, rel_prefix))
    return errors


def main() -> int:
    parser = argparse.ArgumentParser(description="HA Integration Compliance Gate")
    parser.add_argument("--repo-root", default=".", help="Path to integration repository root")
    parser.add_argument("--allow-missing-tooltips", action="store_true", help="Allow missing data_description entries")
    args = parser.parse_args()
    errors = check_ha_integration(Path(args.repo_root).resolve(), strict_tooltips=not args.allow_missing_tooltips)
    for err in errors:
        print(err)
    if errors:
        print(f"HA integration check failed with {len(errors)} finding(s).")
        return 1
    print("HA integration check passed.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

#!/usr/bin/env python3
"""Validate FaserF ecosystem connector contracts and public-repo privacy rules."""

from __future__ import annotations

import argparse
import json
import os
import re
from pathlib import Path

__version__ = "10.2.0"

PRIVATE_PATTERNS = (
    re.compile(r"\b[a-z0-9-]+\.tailnet\.[a-z0-9.-]+\b", re.IGNORECASE),
    re.compile(r"\b100\.64\.\d{1,3}\.\d{1,3}\b"),
    re.compile(
        r"\b(komodo|mcphub|omniroute|agx|secrets|oracle-vm|dell-worker|latitude-worker|fabian-pc)\.tailnet\.",
        re.IGNORECASE,
    ),
)

SKIP_FILES = {
    "scripts/check_ecosystem_contracts.py",
    "scripts/check_private_data.py",
    "packages/faserf-ha-templates/src/faserf_ha_templates/config_flow_introspection.py",
    "templates/ha-integration/config_flow_introspection.py",
}

SKIP_DIRS = {".git", "node_modules", ".venv", "__pycache__", "dist", "build"}
SCAN_EXTS = {".py", ".js", ".ts", ".yml", ".yaml", ".json", ".toml", ".sh", ".cs"}
HEALTH_PATTERN = re.compile(r"['\"](/api/health|/health|/healthz)['\"]")


def _load_specs(repo_root: Path) -> dict[str, dict]:
    spec_dir = Path(__file__).resolve().parent.parent / "shared" / "ecosystem"
    if not spec_dir.is_dir():
        spec_dir = repo_root / "shared" / "ecosystem"
    specs: dict[str, dict] = {}
    if not spec_dir.is_dir():
        return specs
    for path in sorted(spec_dir.glob("*-spec.json")):
        try:
            specs[path.stem] = json.loads(path.read_text(encoding="utf-8-sig"))
        except (OSError, json.JSONDecodeError) as exc:
            print(f"::error::Invalid ecosystem spec {path.name}: {exc}")
            raise
    return specs


def _iter_source_files(repo_root: Path):
    for root, dirs, files in os.walk(repo_root):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS]
        root_path = Path(root)
        for name in files:
            path = root_path / name
            if path.suffix.lower() in SCAN_EXTS:
                yield path


def _check_public_privacy(repo_root: Path) -> list[str]:
    errors: list[str] = []
    for path in _iter_source_files(repo_root):
        rel = path.relative_to(repo_root).as_posix()
        if rel.startswith("tests/") or rel in SKIP_FILES:
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        for pat in PRIVATE_PATTERNS:
            m = pat.search(text)
            if m:
                errors.append(f"Privacy leak in {rel}: matched '{m.group(0)}'")
                break
    return errors


def _check_specs(specs: dict[str, dict]) -> list[str]:
    errors: list[str] = []
    required_keys = {
        "mutual-discovery-spec": ("mqtt", "announcement_payload"),
        "mqtt-discovery-spec": (
            "base_topic_pattern",
            "availability",
            "entity_contracts",
        ),
        "ha-auth-spec": ("supported_modes", "session_storage"),
        "update-manifest-spec": ("artifact_types", "github_release_contract"),
    }
    for name, keys in required_keys.items():
        if name not in specs:
            continue
        data = specs[name]
        for key in keys:
            if key not in data:
                errors.append(f"Spec {name}.json missing required key '{key}'")
    return errors


def _check_health_contract(repo_root: Path, archetype: str) -> list[str]:
    if archetype not in {"ha-addon", "container-web"}:
        return []
    for path in _iter_source_files(repo_root):
        if path.suffix.lower() not in {".py", ".js", ".ts", ".go", ".cs"}:
            continue
        try:
            text = path.read_text(encoding="utf-8", errors="ignore")
        except OSError:
            continue
        if HEALTH_PATTERN.search(text):
            return []
    return [f"Archetype '{archetype}' should expose /api/health or /health endpoint"]


def _check_update_conformance(repo_root: Path) -> list[str]:
    conf_dir = (
        Path(__file__).resolve().parent.parent
        / "shared"
        / "ecosystem"
        / "update-conformance"
    )
    if not conf_dir.is_dir():
        conf_dir = repo_root / "shared" / "ecosystem" / "update-conformance"
    if not conf_dir.is_dir():
        return []
    errors: list[str] = []
    required_files = {
        "version_compare.json": ("mutable_tags", "normalize_cases", "compare_cases"),
        "channel_select.json": ("releases", "cases"),
        "asset_select.json": ("sha256sums_sample", "assets", "cases"),
        "http_scenarios.json": ("now_ts", "ttl_seconds", "scenarios"),
        "changelog_aggregate.json": ("releases", "cases"),
    }
    for fname, keys in required_files.items():
        path = conf_dir / fname
        if not path.is_file():
            errors.append(f"Missing update conformance fixture: {fname}")
            continue
        try:
            data = json.loads(path.read_text(encoding="utf-8-sig"))
        except (OSError, json.JSONDecodeError) as exc:
            errors.append(f"Invalid update conformance fixture {fname}: {exc}")
            continue
        for key in keys:
            if key not in data:
                errors.append(f"Conformance fixture {fname} missing key '{key}'")
    for fname in ("atom_sample.xml", "changelog_sample.md"):
        if not (conf_dir / fname).is_file():
            errors.append(f"Missing update conformance fixture: {fname}")
    return errors


def validate_repo(
    repo_root: Path,
    *,
    archetype: str = "generic",
    allow_private: bool = False,
) -> tuple[list[str], list[str]]:
    errors: list[str] = []
    warnings: list[str] = []
    specs = _load_specs(repo_root)
    errors.extend(_check_specs(specs))
    errors.extend(_check_update_conformance(repo_root))
    if not allow_private:
        errors.extend(_check_public_privacy(repo_root))
    warnings.extend(_check_health_contract(repo_root, archetype))
    return errors, warnings


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".", help="Repository root path")
    parser.add_argument("--archetype", default="generic", help="Project archetype")
    parser.add_argument(
        "--allow-private",
        action="store_true",
        help="Skip public-repo private hostname/Tailscale IP checks",
    )
    args = parser.parse_args(argv)
    errors, warnings = validate_repo(
        Path(args.repo_root).resolve(),
        archetype=args.archetype,
        allow_private=args.allow_private,
    )
    for w in warnings:
        print(f"::warning::{w}")
    for e in errors:
        print(f"::error::{e}")
    if errors:
        print(f"Ecosystem contract check failed with {len(errors)} error(s).")
        return 1
    print("Ecosystem contract check passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

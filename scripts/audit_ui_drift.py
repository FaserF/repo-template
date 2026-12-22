#!/usr/bin/env python3
"""Audit local FaserF fleet repositories for UI/UX drift from repo-template v8.0."""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path
from typing import Any

import yaml

ROOT = Path(__file__).resolve().parent.parent
__version__ = "8.0.8"
FLEET_PATH = ROOT / "fleet.yml"
LEGACY_THEME_RE = re.compile(r"localStorage\.setItem\(\s*['\"]theme['\"]")
GOOGLE_FONTS_RE = re.compile(r"fonts\.googleapis\.com")
FASERF_DEP_RE = re.compile(r'"(@faserf/[^"]+)"\s*:\s*"([^"]+)"')

SCAN_EXTS = {".ts", ".tsx", ".js", ".jsx", ".mjs", ".css", ".astro", ".html"}
SKIP_DIRS = {"node_modules", ".git", "dist", ".astro", ".venv", "__pycache__"}


def _iter_ui_files(repo_dir: Path) -> list[Path]:
    found: list[Path] = []
    for sub in ("frontend", "web", "src", "Configuration"):
        base = repo_dir / sub
        if not base.is_dir():
            continue
        for path in base.rglob("*"):
            if path.is_file() and path.suffix in SCAN_EXTS:
                if not any(part in SKIP_DIRS for part in path.parts):
                    found.append(path)
    return found


def audit_repo(repo_dir: Path) -> dict[str, Any]:
    """Return UI drift findings for a single repository."""
    findings: dict[str, Any] = {
        "repo": repo_dir.name,
        "vendored_dirs": [],
        "legacy_theme_writes": [],
        "google_fonts_refs": [],
        "faserf_deps": {},
    }
    for rel in (
        "frontend/shared",
        "frontend/src/vendor/faserf",
        "web/src/shared",
        "vendor/faserf",
    ):
        if (repo_dir / rel).is_dir():
            findings["vendored_dirs"].append(rel)

    for pkg_rel in ("package.json", "frontend/package.json", "web/package.json"):
        pkg = repo_dir / pkg_rel
        if pkg.is_file():
            text = pkg.read_text(encoding="utf-8", errors="replace")
            for name, ver in FASERF_DEP_RE.findall(text):
                findings["faserf_deps"][name] = ver

    for file_path in _iter_ui_files(repo_dir):
        text = file_path.read_text(encoding="utf-8", errors="replace")
        rel_str = str(file_path.relative_to(repo_dir)).replace("\\", "/")
        if LEGACY_THEME_RE.search(text):
            findings["legacy_theme_writes"].append(rel_str)
        if GOOGLE_FONTS_RE.search(text):
            findings["google_fonts_refs"].append(rel_str)

    return findings


def main() -> int:
    parser = argparse.ArgumentParser(
        description="Audit FaserF fleet repos for UI drift."
    )
    parser.add_argument(
        "--workspace",
        type=Path,
        default=ROOT.parent,
        help="Parent dir containing local clones.",
    )
    parser.add_argument(
        "--all", action="store_true", help="Include repos with zero findings."
    )
    parser.add_argument("--json", action="store_true", help="Emit JSON output.")
    args = parser.parse_args()

    fleet = yaml.safe_load(FLEET_PATH.read_text(encoding="utf-8"))
    repo_names = [
        entry["name"]
        for entry in fleet.get("repos", [])
        if isinstance(entry, dict) and entry.get("name")
    ]

    reports: list[dict[str, Any]] = []
    for name in repo_names:
        repo_dir = args.workspace / name
        if not (repo_dir / ".git").exists():
            continue
        rep = audit_repo(repo_dir)
        has_drift = bool(
            rep["vendored_dirs"]
            or rep["legacy_theme_writes"]
            or rep["google_fonts_refs"]
            or any(
                not v.startswith("^8.") and not v.startswith("8.")
                for v in rep["faserf_deps"].values()
            )
        )
        if args.all or has_drift:
            reports.append(rep)

    if args.json:
        print(json.dumps(reports, indent=2))
        return 0

    for rep in reports:
        issues: list[str] = []
        if rep["vendored_dirs"]:
            issues.append(f"vendored={rep['vendored_dirs']}")
        if rep["legacy_theme_writes"]:
            issues.append(f"legacy_theme={len(rep['legacy_theme_writes'])}")
        if rep["google_fonts_refs"]:
            issues.append(f"google_fonts={len(rep['google_fonts_refs'])}")
        skew = {
            k: v
            for k, v in rep["faserf_deps"].items()
            if not v.startswith("^8.") and not v.startswith("8.")
        }
        if skew:
            issues.append(f"version_skew={skew}")
        print(f"{rep['repo']}: " + ("; ".join(issues) if issues else "clean"))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

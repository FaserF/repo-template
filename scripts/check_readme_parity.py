#!/usr/bin/env python3
"""Validate README.md link integrity, version parity, and config/code alignment."""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

_HERE = Path(__file__).resolve().parent
if str(_HERE) not in sys.path:
    sys.path.insert(0, str(_HERE))

from readme_introspect import detect_version  # noqa: E402

__version__ = "11.0.0"

_LINK_RE = re.compile(r"\[[^\]]*\]\(([^)#\s]+)(?:#[^)\s]*)?\)")
_IGNORE_PREFIXES = (
    "http://",
    "https://",
    "mailto:",
    "tel:",
    "data:",
    "conversation://",
    "file://",
)


def _strip_code_and_jinja(text: str) -> str:
    cleaned = re.sub(r"```.*?```", "", text, flags=re.DOTALL)
    cleaned = re.sub(r"`[^`\n]+`", "", cleaned)
    cleaned = re.sub(r"\{\{.*?\}\}", "", cleaned)
    return cleaned


def check_readme_links(repo_root: Path, text: str) -> list[str]:
    """Return errors for broken relative file/directory links in README.md."""
    errors: list[str] = []
    for match in _LINK_RE.finditer(_strip_code_and_jinja(text)):
        target = match.group(1).strip()
        if (
            not target
            or target.startswith(_IGNORE_PREFIXES)
            or "{{" in target
            or (target.startswith("{") and target.endswith("}"))
        ):
            continue
        if target.startswith("/"):
            candidate = repo_root / target.lstrip("/")
        else:
            candidate = (repo_root / target).resolve()
        if not candidate.exists():
            errors.append(f"Broken relative link in README.md: {target}")
    return errors


def check_readme_version_parity(repo_root: Path, text: str) -> list[str]:
    """Flag explicit hardcoded stale version tags when canonical version is detectable."""
    canonical = detect_version(repo_root)
    if not canonical:
        return []
    m = re.search(
        r"(?im)^\s*(?:current\s+)?version[:\s]+`?v?(\d+\.\d+\.\d+(?:[-.\w]*)?)`?\s*$",
        text,
    )
    if not m:
        return []
    documented = m.group(1).lstrip("v")
    if documented != canonical.lstrip("v"):
        return [
            f"README version mismatch: documented={documented!r}, canonical={canonical!r}"
        ]
    return []


def check_readme_sections(text: str, *, auto_mode: bool) -> list[str]:
    """Verify standardized Wave 3 sections exist in auto-generated READMEs."""
    if not auto_mode:
        return []
    required = (
        "Architecture",
        "Prerequisites",
        "Quickstart",
        "Configuration",
        "Ecosystem Connectors",
        "Troubleshooting",
    )
    missing = [sec for sec in required if sec.lower() not in text.lower()]
    return [f"Missing required auto-README section: {sec}" for sec in missing]


def check_readme_standards(repo_root: Path, text: str) -> list[str]:
    """Flag retired banners, bogus docs badges, and private-repo dynamic badges."""
    errors: list[str] = []
    if "capsule-render.vercel.app" in text:
        errors.append(
            "Deprecated capsule-render banner detected in README.md; re-render via repo-template."
        )
    if re.search(r"docs-[^\)\s]+.*github\.com/apps/faserf-hermes-agent", text):
        errors.append(
            "Invalid docs badge pointing to github.com/apps/faserf-hermes-agent in README.md."
        )
    try:
        from scripts.repo_config import resolve_repo_config_path
    except ImportError:
        from repo_config import resolve_repo_config_path  # type: ignore[import-not-found,no-redef]

    cfg_path = resolve_repo_config_path(repo_root)
    if cfg_path is not None:
        cfg_text = cfg_path.read_text(encoding="utf-8-sig", errors="ignore")
        if (
            re.search(r"(?m)^\s*private\s*:\s*true\s*$", cfg_text)
            and "img.shields.io/github/" in text
        ):
            errors.append(
                "Private repository README.md contains dynamic img.shields.io/github/ badge(s)."
            )
    return errors


def check_repo_parity(
    repo_root: Path, *, require_auto_sections: bool = False
) -> list[str]:
    """Run all README parity checks for ``repo_root``."""
    readme_path = repo_root / "README.md"
    if not readme_path.is_file():
        return ["README.md is missing"]
    text = readme_path.read_text(encoding="utf-8-sig")
    errors: list[str] = []
    errors.extend(check_readme_links(repo_root, text))
    errors.extend(check_readme_version_parity(repo_root, text))
    errors.extend(check_readme_standards(repo_root, text))
    auto_mode = require_auto_sections or "<!-- readme:auto-start -->" in text
    errors.extend(check_readme_sections(text, auto_mode=auto_mode))
    return errors


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."), help="Repository root")
    parser.add_argument(
        "--require-auto-sections",
        action="store_true",
        help="Fail if standardized Wave 3 sections are missing",
    )
    args = parser.parse_args(argv)
    errors = check_repo_parity(
        args.root.resolve(),
        require_auto_sections=args.require_auto_sections,
    )
    if errors:
        for err in errors:
            print(f"ERROR: {err}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

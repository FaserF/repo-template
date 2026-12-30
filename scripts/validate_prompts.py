#!/usr/bin/env python3
"""Validate centralized FaserF v11 prompt playbooks under prompts/."""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path
from typing import Any

import yaml

REPO_ROOT = Path(__file__).resolve().parent.parent
__version__ = "12.6.10"
ALLOWED_CATEGORIES = (
    "scaffolding",
    "architecture",
    "quality",
    "devops",
    "docs",
    "homeassistant",
)
REQUIRED_FRONTMATTER_KEYS = (
    "id",
    "title",
    "category",
    "summary",
    "recommended_for",
    "replaces",
)
BANNED_PATTERNS: tuple[tuple[str, re.Pattern[str]], ...] = (
    (
        "legacy NO INTERACTIVITY directive",
        re.compile(r"\bNO INTERACTIVITY\b", re.IGNORECASE),
    ),
    (
        "legacy IMMEDIATE EXECUTION directive",
        re.compile(r"\bIMMEDIATE EXECUTION\b", re.IGNORECASE),
    ),
    ("legacy Portainer stack target", re.compile(r"\bPortainer\b", re.IGNORECASE)),
    ("personal domain leak", re.compile(r"\bfabiseitz\.de\b", re.IGNORECASE)),
    (
        "private/Tailscale IP leak",
        re.compile(
            r"\b(?:192\.168\.\d{1,3}\.\d{1,3}"
            r"|10\.\d{1,3}\.\d{1,3}\.\d{1,3}"
            r"|172\.(?:1[6-9]|2\d|3[01])\.\d{1,3}\.\d{1,3}"
            r"|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.\d{1,3}\.\d{1,3})\b"
        ),
    ),
    (
        "home directory path leak",
        re.compile(r"(?<![A-Za-z0-9_.-])(?:/Users/|/home/|[A-Za-z]:\\Users\\)"),
    ),
)
MAX_LINES = 500


def parse_frontmatter(text: str) -> tuple[dict[str, Any] | None, str]:
    """Parse leading YAML frontmatter block and return (metadata, body)."""
    if not text.startswith("---\n"):
        return None, text
    end_idx = text.find("\n---\n", 4)
    if end_idx == -1:
        return None, text
    raw_yaml = text[4:end_idx]
    body = text[end_idx + 5 :]
    loaded = yaml.safe_load(raw_yaml)
    if not isinstance(loaded, dict):
        return None, body
    return loaded, body


def validate_playbook_file(filepath: Path, prompts_root: Path) -> list[str]:
    """Validate a single prompt playbook Markdown file and return error strings."""
    errors: list[str] = []
    rel_path = filepath.relative_to(prompts_root)
    rel_posix = rel_path.as_posix()

    if not filepath.is_file():
        return [f"File not found: {rel_posix}"]

    content = filepath.read_text(encoding="utf-8")
    line_count = len(content.splitlines())
    if line_count > MAX_LINES:
        errors.append(f"{rel_posix}: {line_count} lines exceeds <= {MAX_LINES} limit")

    for label, pattern in BANNED_PATTERNS:
        if pattern.search(content):
            errors.append(f"{rel_posix}: contains forbidden {label}")

    if rel_posix == "README.md":
        if "/grill-me" not in content or "scripts/run_prompt.py" not in content:
            errors.append(
                "README.md: must document /grill-me and scripts/run_prompt.py"
            )
        return errors

    parts = rel_path.parts
    if len(parts) != 2:
        errors.append(
            f"{rel_posix}: playbooks must live at prompts/<category>/<slug>.md"
        )
        return errors

    category_dir, filename = parts
    if category_dir not in ALLOWED_CATEGORIES:
        errors.append(
            f"{rel_posix}: unknown category '{category_dir}' (allowed: {', '.join(ALLOWED_CATEGORIES)})"
        )

    meta, body = parse_frontmatter(content)
    if meta is None:
        errors.append(f"{rel_posix}: missing valid YAML frontmatter block")
        return errors

    for key in REQUIRED_FRONTMATTER_KEYS:
        if not meta.get(key):
            errors.append(f"{rel_posix}: missing required frontmatter key '{key}'")

    expected_id = f"{category_dir}/{filename.removesuffix('.md')}"
    if meta.get("id") != expected_id:
        errors.append(
            f"{rel_posix}: frontmatter id '{meta.get('id')}' must match '{expected_id}'"
        )
    if meta.get("category") != category_dir:
        errors.append(
            f"{rel_posix}: frontmatter category '{meta.get('category')}' must match folder '{category_dir}'"
        )

    required_markers = (
        ("Mandatory Interactive `/grill-me` Intake", "/grill-me intake section"),
        ("FaserF/repo-template", "Template-First centralization mandate"),
        ("gh", "local gh CLI guidance"),
        ("MCPHub", "external MCPHub MCP guidance"),
        ("Verification Checklist", "Verification Checklist section"),
    )
    for needle, desc in required_markers:
        if needle not in body:
            errors.append(f"{rel_posix}: missing {desc} ('{needle}')")

    return errors


def _changed_prompt_files(
    base_ref: str, repo_root: Path, prompts_root: Path
) -> set[Path] | None:
    proc = subprocess.run(
        ["git", "diff", "--name-only", f"{base_ref}...HEAD"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        check=False,
    )
    if proc.returncode != 0:
        return None
    rel_prompts = prompts_root.relative_to(repo_root).as_posix()
    selected: set[Path] = set()
    for line in proc.stdout.splitlines():
        clean = line.strip()
        if clean.startswith(f"{rel_prompts}/") and clean.endswith(".md"):
            selected.add((repo_root / clean).resolve())
    return selected


def validate_prompts_tree(
    prompts_root: Path,
    *,
    changed_only: bool = False,
    base_ref: str = "origin/main",
) -> list[str]:
    """Validate all Markdown files in prompts_root and return any errors."""
    if not prompts_root.is_dir():
        return [f"Prompts directory not found: {prompts_root}"]

    md_files = sorted(prompts_root.rglob("*.md"))
    if not md_files:
        return [f"No Markdown files found in {prompts_root}"]

    non_md = [
        p.relative_to(prompts_root).as_posix()
        for p in sorted(prompts_root.rglob("*"))
        if p.is_file() and p.suffix.lower() != ".md"
    ]
    errors = [f"Non-Markdown asset not allowed in prompts/: {item}" for item in non_md]

    filter_set: set[Path] | None = None
    if changed_only:
        filter_set = _changed_prompt_files(base_ref, REPO_ROOT, prompts_root)

    for md in md_files:
        if filter_set is not None and filter_set and md.resolve() not in filter_set:
            continue
        errors.extend(validate_playbook_file(md, prompts_root))

    return errors


def main(argv: list[str] | None = None) -> int:
    """CLI entrypoint for prompt playbook validation."""
    parser = argparse.ArgumentParser(
        description="Validate FaserF v11 prompt playbooks."
    )
    parser.add_argument(
        "--prompts-dir",
        type=Path,
        default=REPO_ROOT / "prompts",
        help="Path to prompts directory (default: <repo>/prompts)",
    )
    parser.add_argument(
        "--changed-only", action="store_true", help="Validate only changed files"
    )
    parser.add_argument(
        "--base-ref", default="origin/main", help="Git base ref for --changed-only"
    )
    args = parser.parse_args(argv)

    errors = validate_prompts_tree(
        args.prompts_dir.resolve(),
        changed_only=args.changed_only,
        base_ref=args.base_ref,
    )
    if errors:
        print("Prompt playbook validation failed:", file=sys.stderr)
        for err in errors:
            print(f" - {err}", file=sys.stderr)
        return 1

    count = len(list(args.prompts_dir.rglob("*.md")))
    print(f"Validated {count} file(s) in {args.prompts_dir}: all checks passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

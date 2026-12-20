#!/usr/bin/env python3
"""Universal Multi-Language Project Statistics Collector (ported from CUSM).

Counts source files, non-empty lines, and test functions across Python, JS/TS,
Go, C#, Dart, PHP, Shell, CSS, and Astro. Writes lightweight JSON for AboutModal
UI badges or prints to stdout.
"""

from __future__ import annotations

import argparse
import datetime
import json
import os
import re
import sys
from pathlib import Path
from typing import Any

__version__ = "3.0.0"

EXT_GROUPS: dict[str, set[str]] = {
    "python": {".py"},
    "web": {".js", ".jsx", ".ts", ".tsx", ".mjs", ".css", ".astro", ".html"},
    "go": {".go"},
    "dotnet": {".cs"},
    "dart": {".dart"},
    "php": {".php"},
    "shell": {".sh", ".ps1"},
    "docs": {".md", ".mdx"},
    "config": {".yml", ".yaml", ".toml", ".json"},
}

EXCLUDE_DIRS = {
    ".git",
    "node_modules",
    "dist",
    "build",
    "coverage",
    ".pytest_cache",
    ".mypy_cache",
    ".ruff_cache",
    "__pycache__",
    ".venv",
    "venv",
    ".astro",
    ".tmp-e2e-shots",
    ".tmp-ui-shots",
}

TEST_PATTERNS = {
    ".py": re.compile(r"^\s*(?:async\s+)?def\s+test_", re.MULTILINE),
    ".js": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".jsx": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".ts": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".tsx": re.compile(r"^\s*(?:test|it)\s*\(", re.MULTILINE),
    ".go": re.compile(r"^func\s+Test\w+\(", re.MULTILINE),
    ".cs": re.compile(r"\[(?:Fact|Theory)\]", re.MULTILINE),
    ".dart": re.compile(r"^\s*test(?:Widgets)?\s*\(", re.MULTILINE),
}


def _classify_ext(ext: str) -> str | None:
    for group, exts in EXT_GROUPS.items():
        if ext in exts:
            return group
    return None


def collect_stats(repo_root: Path) -> dict[str, Any]:
    """Collect file, LOC, and test statistics for a repository."""
    version_file = repo_root / "VERSION"
    version = version_file.read_text(encoding="utf-8").strip() if version_file.is_file() else "unknown"

    by_group: dict[str, dict[str, int]] = {g: {"files": 0, "lines": 0} for g in EXT_GROUPS}
    total_files = 0
    total_lines = 0
    test_files = 0
    test_cases = 0

    for root_str, dirs, files in os.walk(repo_root):
        dirs[:] = [d for d in dirs if d not in EXCLUDE_DIRS]
        for fname in files:
            path = Path(root_str) / fname
            ext = path.suffix.lower()
            group = _classify_ext(ext)
            if group is None:
                continue
            try:
                content = path.read_text(encoding="utf-8", errors="ignore")
            except OSError:
                continue
            loc = sum(1 for line in content.splitlines() if line.strip())
            by_group[group]["files"] += 1
            by_group[group]["lines"] += loc
            total_files += 1
            total_lines += loc

            is_test_file = (
                fname.startswith("test_")
                or ".test." in fname
                or ".spec." in fname
                or fname.endswith("_test.go")
                or fname.endswith("Tests.cs")
                or fname.endswith("_test.dart")
            )
            pat = TEST_PATTERNS.get(ext)
            if is_test_file and pat is not None:
                test_files += 1
                test_cases += len(pat.findall(content))

    return {
        "repo": repo_root.name,
        "version": version,
        "generated_at": datetime.datetime.now(datetime.UTC).isoformat(),
        "code": {
            "by_group": {k: v for k, v in by_group.items() if v["files"] > 0},
            "total": {"files": total_files, "lines": total_lines},
        },
        "tests": {"files": test_files, "cases": test_cases},
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Collect multi-language repository statistics.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--out", default="", help="Optional output JSON path")
    args = parser.parse_args(argv)

    stats = collect_stats(Path(args.repo_root).resolve())
    payload = json.dumps(stats, indent=2)
    if args.out:
        out_path = Path(args.out)
        out_path.parent.mkdir(parents=True, exist_ok=True)
        out_path.write_text(payload + "\n", encoding="utf-8")
    else:
        print(payload)
    return 0


if __name__ == "__main__":
    sys.exit(main())

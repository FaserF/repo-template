#!/usr/bin/env python3
"""Reject non-UTF-8 files, mojibake, and corrupted '?' emoji substitutions."""

from __future__ import annotations

import argparse
import re
import sys
import tempfile
from collections.abc import Iterable
from dataclasses import dataclass
from pathlib import Path

__version__ = "12.7.4"

TEXT_EXTENSIONS = {
    ".md",
    ".markdown",
    ".yml",
    ".yaml",
    ".json",
    ".py",
    ".sh",
    ".txt",
    ".toml",
    ".html",
    ".css",
    ".js",
    ".jsx",
    ".ts",
    ".tsx",
}

SKIP_DIRS = {
    ".git",
    "node_modules",
    ".venv",
    "venv",
    "__pycache__",
    ".ruff_cache",
    ".pytest_cache",
    ".mypy_cache",
    "dist",
    "build",
}

EXCLUDED_FILES = {
    "scripts/check_encoding.py",
    "tests/test_encoding.py",
}
_GENERATED_BUNDLE_FRAGS = (
    "/static/panel/",
    "/static/dashboard/",
    "/static/assets/",
)


def _is_generated_bundle(rel_path: str) -> bool:
    norm = f"/{rel_path.replace(chr(92), '/').lstrip('/')}"
    return any(frag in norm for frag in _GENERATED_BUNDLE_FRAGS)

MOJIBAKE_RE = re.compile(
    r"(?:\ufffd|\u00f0\u0178|\u00e2\u0153|\u00e2\u0161|\u00c3\u00a4|\u00c3\u00b6|\u00c3\u00bc|\u00c3\u0178|\u00e2\u20ac\u2122|\u00e2\u20ac\u201c|\u00e2\u20ac\u201d|\u00e2\u20ac\u0153)"
)

CORRUPTED_Q_MD_RE = re.compile(
    r"(?:"
    r"^#{1,6}\s+\?+(?:\s|$)"
    r"|\[\?+\s+[^\]]+\]\("
    r"|\|\s*\?{1,4}\s*(?:\||$)"
    r"|<strong>\?+\s+"
    r"|#\?+-[a-z0-9-]+"
    r"|^[-*]\s+\?{2,}\s+"
    r"|^>\s+\?{2,}\s+"
    r")"
)


@dataclass(frozen=True)
class EncodingViolation:
    path: str
    line_number: int
    category: str
    snippet: str


def _is_utf16_or_utf32(raw: bytes) -> bool:
    return raw.startswith(
        (b"\xff\xfe", b"\xfe\xff", b"\x00\x00\xfe\xff", b"\xff\xfe\x00\x00")
    )


def scan_text(rel_path: str, text: str) -> list[EncodingViolation]:
    """Scan decoded UTF-8 text for mojibake or corrupted '?' emoji substitutions."""
    if rel_path in EXCLUDED_FILES or _is_generated_bundle(rel_path):
        return []
    violations: list[EncodingViolation] = []
    is_markup = Path(rel_path).suffix.lower() in {
        ".md",
        ".markdown",
        ".yml",
        ".yaml",
        ".json",
    }
    for idx, line in enumerate(text.splitlines(), 1):
        if MOJIBAKE_RE.search(line):
            violations.append(
                EncodingViolation(
                    rel_path, idx, "mojibake-or-replacement-char", line.strip()[:100]
                )
            )
            continue
        if is_markup and CORRUPTED_Q_MD_RE.search(line):
            # Allow MkDocs admonition syntax: ??? info "..." or ???+ note
            if re.match(r"^\s*\?{3}\+?\s+[a-z]+", line):
                continue
            violations.append(
                EncodingViolation(
                    rel_path, idx, "corrupted-question-mark-emoji", line.strip()[:100]
                )
            )
    return violations


def scan_directory(root: Path) -> list[EncodingViolation]:
    """Walk root and check all matching text files for encoding issues."""
    violations: list[EncodingViolation] = []
    for path in sorted(root.rglob("*")):
        if not path.is_file():
            continue
        if any(part in SKIP_DIRS for part in path.parts):
            continue
        if path.suffix.lower() not in TEXT_EXTENSIONS:
            continue
        rel_path = path.relative_to(root).as_posix()
        if rel_path in EXCLUDED_FILES or _is_generated_bundle(rel_path):
            continue
        raw = path.read_bytes()
        if _is_utf16_or_utf32(raw):
            violations.append(EncodingViolation(rel_path, 0, "utf16-or-utf32-bom", ""))
            continue
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            violations.append(EncodingViolation(rel_path, 0, "invalid-utf8", ""))
            continue
        violations.extend(scan_text(rel_path, text))
    return violations


def _self_test() -> None:
    assert scan_text("README.md", "## 🧭 Quick Links\n| ✅ Easy | 🚀 Fast |\n") == []
    assert scan_text("docs/lim.md", '??? info "Routing"\n') == []
    assert scan_text("app.ts", "const x = a ?? b;\n") == []
    assert len(scan_text("README.md", "## ?? Quick Links\n")) == 1
    assert len(scan_text("README.md", "| ? | ? |\n")) == 1
    assert len(scan_text("README.md", "[? Features](#-features)\n")) == 1
    assert len(scan_text("README.md", "[Options](#?-options-flow)\n")) == 1
    assert (
        len(
            scan_text(
                ".github/changelog-config.json",
                '"title": "\u00f0\u0178\u0161\u20ac Features"\n',
            )
        )
        == 1
    )
    assert len(scan_text("README.md", "bad \ufffd char\n")) == 1

    with tempfile.TemporaryDirectory() as tmp:
        bad = Path(tmp) / "bad.json"
        bad.write_bytes(b"\xff\xfe[\x00]\x00")
        found = scan_directory(Path(tmp))
        assert len(found) == 1 and found[0].category == "utf16-or-utf32-bom"


def _format_violations(violations: Iterable[EncodingViolation]) -> list[str]:
    return [
        f"{v.path}:{v.line_number}: [{v.category}] {v.snippet}".rstrip()
        for v in violations
    ]


def scan_files(root: Path, rel_paths: Iterable[str]) -> list[EncodingViolation]:
    """Scan an explicit subset of relative paths under root for encoding issues."""
    violations: list[EncodingViolation] = []
    for raw_rel in sorted(set(rel_paths)):
        path = (root / raw_rel).resolve()
        if not path.is_file():
            continue
        try:
            rel_path = path.relative_to(root.resolve()).as_posix()
        except ValueError:
            continue
        if rel_path in EXCLUDED_FILES or _is_generated_bundle(rel_path):
            continue
        if path.suffix.lower() not in TEXT_EXTENSIONS:
            continue
        raw = path.read_bytes()
        if _is_utf16_or_utf32(raw):
            violations.append(EncodingViolation(rel_path, 0, "utf16-or-utf32-bom", ""))
            continue
        try:
            text = raw.decode("utf-8")
        except UnicodeDecodeError:
            violations.append(EncodingViolation(rel_path, 0, "invalid-utf8", ""))
            continue
        violations.extend(scan_text(rel_path, text))
    return violations


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--root", type=Path, default=Path("."), help="Repository root to scan"
    )
    parser.add_argument(
        "--files",
        nargs="*",
        default=None,
        help="Optional subset of relative files to scan",
    )
    parser.add_argument(
        "--self-test",
        action="store_true",
        help="Run built-in self-tests before scanning",
    )
    args = parser.parse_args(argv)

    if args.self_test:
        _self_test()

    root = args.root.resolve()
    violations = (
        scan_files(root, args.files) if args.files is not None else scan_directory(root)
    )
    for line in _format_violations(violations):
        print(line, file=sys.stderr)
    return 1 if violations else 0


if __name__ == "__main__":
    raise SystemExit(main())

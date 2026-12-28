#!/usr/bin/env python3
"""Extra Kotlin safety rules: KDoc nested block comments & unguarded API 31 calls.

Imported by ``scripts/check_kotlin_safety.py`` so that file stays <= 500 lines.
"""

from __future__ import annotations

import pathlib
import re

__version__ = "12.5.1"

_API31_CALL_RE = re.compile(r"\b(?:WallpaperColors\s*\.\s*colorHints|\.colorHints\b)")
_API31_GUARD_RE = re.compile(
    r"(?:SDK_INT\s*>=\s*(?:Build\.VERSION_CODES\.S|31)\b|"
    r"@RequiresApi\s*\(\s*(?:value\s*=\s*)?(?:Build\.VERSION_CODES\.S|31)\b)"
)


def _is_test_path(path: pathlib.Path) -> bool:
    return (
        "test" in path.parts
        or "androidTest" in path.parts
        or path.name.endswith("Test.kt")
    )


def check_kdoc_nested_block_comments(path: pathlib.Path, raw: str) -> list[str]:
    """Flag nested ``/*`` inside Kotlin block/KDoc comments and unclosed comments.

    Kotlin supports nested block comments; an accidental ``/*`` (e.g. from URL
    globs like ``https://host/*``) inside a KDoc breaks ``kotlinc`` at EOF.
    """
    errors: list[str] = []
    n = len(raw)
    i = 0
    line = 1
    comment_depth = 0
    comment_start_line = 0
    in_line_comment = False
    in_str = False
    in_triple = False
    in_char = False

    while i < n:
        ch = raw[i]
        nxt = raw[i + 1] if i + 1 < n else ""

        if ch == "\n":
            line += 1
            in_line_comment = False
            i += 1
            continue

        if in_line_comment:
            i += 1
            continue

        if comment_depth > 0:
            if ch == "/" and nxt == "*":
                comment_depth += 1
                errors.append(
                    f"{path}:{line}: [KDOC_NESTED_BLOCK_COMMENT] Nested '/*' inside block/KDoc comment "
                    f"(opened at line {comment_start_line}); escape or rephrase to avoid kotlinc errors"
                )
                i += 2
                continue
            if ch == "*" and nxt == "/":
                comment_depth -= 1
                i += 2
                continue
            i += 1
            continue

        if in_triple:
            if raw[i : i + 3] == '"""':
                in_triple = False
                i += 3
                continue
            i += 1
            continue

        if in_str:
            if ch == "\\" and i + 1 < n:
                if nxt == "\n":
                    line += 1
                i += 2
                continue
            if ch == '"':
                in_str = False
            i += 1
            continue

        if in_char:
            if ch == "\\" and i + 1 < n:
                if nxt == "\n":
                    line += 1
                i += 2
                continue
            if ch == "'":
                in_char = False
            i += 1
            continue

        if ch == "/" and nxt == "/":
            in_line_comment = True
            i += 2
            continue
        if ch == "/" and nxt == "*":
            comment_depth = 1
            comment_start_line = line
            i += 2
            continue
        if raw[i : i + 3] == '"""':
            in_triple = True
            i += 3
            continue
        if ch == '"':
            in_str = True
            i += 1
            continue
        if ch == "'":
            in_char = True
            i += 1
            continue
        i += 1

    if comment_depth > 0:
        errors.append(
            f"{path}:{comment_start_line}: [KDOC_UNCLOSED_BLOCK_COMMENT] Unclosed block/KDoc comment "
            f"(remaining nesting depth {comment_depth})"
        )
    return errors


def _strip_comments_and_strings(raw: str) -> str:
    def _blank(match: re.Match[str]) -> str:
        return "".join("\n" if ch == "\n" else " " for ch in match.group(0))

    text = re.sub(r"//[^\n]*", _blank, raw)
    text = re.sub(r"/\*[\s\S]*?\*/", _blank, text)
    text = re.sub(r'"""[\s\S]*?"""', _blank, text)
    text = re.sub(r'"(?:\\.|[^"\\\n])*"', _blank, text)
    return text


def check_unguarded_api31_calls(path: pathlib.Path, raw: str) -> list[str]:
    """Flag Android API 31 ``WallpaperColors.colorHints`` calls without SDK_INT >= S guard."""
    if _is_test_path(path):
        return []
    text = _strip_comments_and_strings(raw)
    hits = list(_API31_CALL_RE.finditer(text))
    if not hits:
        return []
    if _API31_GUARD_RE.search(text):
        return []
    errors: list[str] = []
    for match in hits:
        ln = text.count("\n", 0, match.start()) + 1
        errors.append(
            f"{path}:{ln}: [UNGUARDED_API_31_CALL] '.colorHints' requires Build.VERSION.SDK_INT >= Build.VERSION_CODES.S (API 31) or @RequiresApi(31)"
        )
    return errors


def scan_extra_kotlin_rules(path: pathlib.Path, raw: str) -> list[str]:
    """Run all supplemental Kotlin safety rules against one source file."""
    return [
        *check_kdoc_nested_block_comments(path, raw),
        *check_unguarded_api31_calls(path, raw),
    ]

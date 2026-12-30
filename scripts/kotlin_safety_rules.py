#!/usr/bin/env python3
"""Extra Kotlin safety rules: KDoc nested block comments & unguarded API 31 calls.

Imported by ``scripts/check_kotlin_safety.py`` so that file stays <= 500 lines.
"""

from __future__ import annotations

import pathlib
import re

__version__ = "12.6.10"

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


def check_android_manifest_safety(manifest_path: pathlib.Path) -> list[str]:
    """Flag DreamActivity process mismatches and RecognitionService missing metadata."""
    try:
        raw = manifest_path.read_text(encoding="utf-8", errors="replace")
    except OSError:
        return []
    errors: list[str] = []
    services = list(re.finditer(r"<service\b[\s\S]*?(?:/>|</service>)", raw))
    dream_services = [m for m in services if "BIND_DREAM_SERVICE" in m.group(0)]
    if any('android:process=":dream"' in m.group(0) for m in dream_services):
        for m in dream_services:
            if 'android:process=":dream"' not in m.group(0):
                ln = raw.count("\n", 0, m.start()) + 1
                errors.append(
                    f"{manifest_path}:{ln}: [DREAM_ACTIVITY_PROCESS_MISMATCH] DreamService missing android:process=\":dream\""
                )
        act_match = re.search(
            r"<activity\b[^>]*android:name=\"android\.service\.dreams\.DreamActivity\"[^>]*>",
            raw,
        )
        if not act_match or 'android:process=":dream"' not in act_match.group(0):
            errors.append(
                f"{manifest_path}:1: [DREAM_ACTIVITY_PROCESS_MISMATCH] Manifest isolates DreamService in :dream "
                "without binding android.service.dreams.DreamActivity to android:process=\":dream\""
            )
    for m in services:
        block = m.group(0)
        if "android.speech.RecognitionService" in block and 'android:name="android.speech"' not in block:
            ln = raw.count("\n", 0, m.start()) + 1
            errors.append(
                f"{manifest_path}:{ln}: [RECOGNITION_SERVICE_MISSING_METADATA] RecognitionService missing "
                '<meta-data android:name="android.speech" android:resource="@xml/..." />'
            )
    return errors


def scan_extra_kotlin_rules(path: pathlib.Path, raw: str) -> list[str]:
    """Run all supplemental Kotlin safety rules against one source file."""
    return [
        *check_kdoc_nested_block_comments(path, raw),
        *check_unguarded_api31_calls(path, raw),
    ]

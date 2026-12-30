#!/usr/bin/env python3
"""Validate and optionally auto-sanitize YAML frontmatter in Antigravity rule Markdown files."""

from __future__ import annotations

import argparse
import json
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

SCALAR_KEYS = frozenset(
    {"trigger", "description", "globs", "glob", "paths", "name", "alwaysApply"}
)


def _split_frontmatter(text: str) -> tuple[list[str] | None, str]:
    normalized = text.replace("\r\n", "\n")
    if not normalized.startswith("---\n"):
        return None, normalized
    end_idx = normalized.find("\n---", 4)
    if end_idx == -1:
        return None, normalized
    header = normalized[4:end_idx].split("\n")
    rest_start = end_idx + 4
    if rest_start < len(normalized) and normalized[rest_start : rest_start + 1] == "\n":
        rest_start += 1
    return header, normalized[rest_start:]


def _inspect_and_fix_lines(lines: list[str]) -> tuple[list[str], list[str]]:
    """Detect YAML sequence values assigned to scalar rule keys and flatten them to comma-separated strings."""
    errors: list[str] = []
    out: list[str] = []
    i = 0
    while i < len(lines):
        raw = lines[i]
        stripped = raw.strip()
        if not stripped or stripped.startswith("#"):
            out.append(raw)
            i += 1
            continue
        if ":" in raw and not raw.startswith((" ", "\t", "-")):
            key, val = raw.split(":", 1)
            k_clean = key.strip()
            v_clean = val.strip()
            # Inline YAML list e.g. globs: ["*.py", "*.md"]
            if (
                k_clean in SCALAR_KEYS
                and v_clean.startswith("[")
                and v_clean.endswith("]")
            ):
                inner = [
                    item.strip().strip("\"'")
                    for item in v_clean[1:-1].split(",")
                    if item.strip()
                ]
                errors.append(
                    f"key '{k_clean}' has inline YAML sequence (cannot unmarshal !!seq into string)"
                )
                out.append(f'{k_clean}: "{", ".join(inner)}"')
                i += 1
                continue
            # Block YAML list e.g. paths:\n  - a\n  - b
            if k_clean in SCALAR_KEYS and not v_clean:
                j = i + 1
                items: list[str] = []
                while j < len(lines) and (
                    lines[j].startswith((" ", "\t"))
                    or lines[j].strip().startswith("- ")
                ):
                    sub = lines[j].strip()
                    if sub.startswith("- "):
                        items.append(sub[2:].strip().strip("\"'"))
                        j += 1
                    elif not sub:
                        j += 1
                    else:
                        break
                if items:
                    errors.append(
                        f"key '{k_clean}' has block YAML sequence (cannot unmarshal !!seq into string)"
                    )
                    out.append(f'{k_clean}: "{", ".join(items)}"')
                    i = j
                    continue
        out.append(raw)
        i += 1
    return out, errors


def check_file(path: Path, *, fix: bool = False) -> dict[str, Any]:
    text = path.read_text(encoding="utf-8", errors="replace")
    header, body = _split_frontmatter(text)
    if header is None:
        return {"path": str(path), "ok": True, "errors": [], "fixed": False}
    fixed_lines, errors = _inspect_and_fix_lines(header)
    fixed = False
    if errors and fix:
        new_text = "---\n" + "\n".join(fixed_lines) + "\n---\n" + body
        path.write_text(new_text, encoding="utf-8")
        fixed = True
    return {
        "path": str(path),
        "ok": not errors or fixed,
        "errors": errors,
        "fixed": fixed,
    }


def iter_rule_files(targets: list[Path]) -> list[Path]:
    found: list[Path] = []
    for t in targets:
        if t.is_file() and t.suffix.lower() == ".md":
            found.append(t)
        elif t.is_dir():
            for fp in sorted(t.rglob("*.md")):
                found.append(fp)
    return found


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Validate/fix YAML frontmatter in rule Markdown files."
    )
    parser.add_argument("paths", nargs="*", help="Files or directories to scan.")
    parser.add_argument(
        "--fix",
        action="store_true",
        help="Auto-flatten YAML sequence values on scalar keys.",
    )
    parser.add_argument("--json", action="store_true", help="Output JSON report.")
    args = parser.parse_args(argv)

    targets = (
        [Path(p) for p in args.paths]
        if args.paths
        else [
            Path(".agents/rules"),
            Path("packages"),
        ]
    )
    files = iter_rule_files([t for t in targets if t.exists()])
    results = [
        check_file(f, fix=args.fix)
        for f in files
        if "rules" in f.parts or len(args.paths) > 0
    ]
    bad = [r for r in results if not r["ok"]]
    if args.json:
        print(
            json.dumps(
                {"checked": len(results), "issues": bad, "ok": not bad}, indent=2
            )
        )
    else:
        for r in results:
            if r["errors"]:
                tag = "FIXED" if r["fixed"] else "ERROR"
                print(f"[{tag}] {r['path']}: {'; '.join(r['errors'])}")
    return 1 if bad else 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Sanitize YAML frontmatter in rule markdown files (prevents !!seq -> string errors)."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

SCALAR_KEYS = frozenset({"trigger", "description", "globs", "glob", "paths", "name", "alwaysApply"})


def sanitize_file(path: Path, *, fix: bool = True) -> bool:
    """Flatten YAML sequence values on scalar frontmatter keys. Returns True if changed/invalid."""
    text = path.read_text(encoding="utf-8", errors="replace").replace("\r\n", "\n")
    if not text.startswith("---\n"):
        return False
    end = text.find("\n---", 4)
    if end == -1:
        return False
    header = text[4:end].split("\n")
    body = text[end + 4 :]
    out: list[str] = []
    changed = False
    i = 0
    while i < len(header):
        raw = header[i]
        if ":" in raw and not raw.startswith((" ", "\t", "-")):
            key, val = raw.split(":", 1)
            kc, vc = key.strip(), val.strip()
            if kc in SCALAR_KEYS and vc.startswith("[") and vc.endswith("]"):
                items = [x.strip().strip("\"'") for x in vc[1:-1].split(",") if x.strip()]
                out.append(f'{kc}: "{", ".join(items)}"')
                changed = True
                i += 1
                continue
            if kc in SCALAR_KEYS and not vc:
                j = i + 1
                items = []
                while j < len(header) and (header[j].startswith((" ", "\t")) or header[j].strip().startswith("- ")):
                    sub = header[j].strip()
                    if sub.startswith("- "):
                        items.append(sub[2:].strip().strip("\"'"))
                    j += 1
                if items:
                    out.append(f'{kc}: "{", ".join(items)}"')
                    changed = True
                    i = j
                    continue
        out.append(raw)
        i += 1
    if changed and fix:
        path.write_text("---\n" + "\n".join(out) + "\n---" + body, encoding="utf-8")
    return changed


def sanitize_dir(root: Path, *, fix: bool = True) -> list[str]:
    """Scan all markdown files under root and return paths fixed or flagged."""
    touched: list[str] = []
    if not root.is_dir():
        return touched
    for md in sorted(root.rglob("*.md")):
        if sanitize_file(md, fix=fix):
            touched.append(str(md))
    return touched


def main() -> int:
    parser = argparse.ArgumentParser(description="Sanitize YAML frontmatter in rules/*.md")
    parser.add_argument("directory", type=Path)
    parser.add_argument("--check", action="store_true", help="Report issues without modifying files")
    args = parser.parse_args()
    touched = sanitize_dir(args.directory, fix=not args.check)
    for item in touched:
        print(item)
    return 1 if (args.check and touched) else 0


if __name__ == "__main__":
    sys.exit(main())

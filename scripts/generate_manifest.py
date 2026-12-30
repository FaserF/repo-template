#!/usr/bin/env python3
"""Opt-in AI Codebase Manifest Generator (ported & cleaned from CUSM).

Produces a compact `project_manifest.json` mapping file tree, Python routes/models,
and frontend components. Never auto-committed to `main`.
"""

from __future__ import annotations

import argparse
import ast
import datetime
import json
import os
import sys
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

IGNORE_DIRS = {
    ".git",
    "__pycache__",
    "node_modules",
    "dist",
    "build",
    "coverage",
    ".pytest_cache",
    ".mypy_cache",
    ".ruff_cache",
    ".venv",
    "venv",
    ".astro",
    ".tmp-e2e-shots",
}

ALLOWED_EXTS = {
    ".py",
    ".js",
    ".jsx",
    ".ts",
    ".tsx",
    ".astro",
    ".go",
    ".cs",
    ".dart",
    ".php",
    ".sh",
    ".css",
    ".yml",
    ".yaml",
    ".toml",
    ".md",
}


def _scan_python_ast(path: Path) -> dict[str, list[dict[str, str]]]:
    routes: list[dict[str, str]] = []
    classes: list[dict[str, str]] = []
    try:
        tree = ast.parse(path.read_text(encoding="utf-8", errors="ignore"))
    except (OSError, SyntaxError):
        return {"routes": routes, "classes": classes}

    for node in ast.walk(tree):
        if isinstance(node, ast.ClassDef):
            doc = (ast.get_docstring(node) or "").splitlines()
            classes.append({"name": node.name, "doc": doc[0] if doc else ""})
        elif isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            for dec in node.decorator_list:
                if (
                    isinstance(dec, ast.Call)
                    and isinstance(dec.func, ast.Attribute)
                    and dec.func.attr
                    in {"get", "post", "put", "delete", "patch", "websocket"}
                ):
                    route_path = (
                        str(dec.args[0].value)
                        if dec.args and isinstance(dec.args[0], ast.Constant)
                        else "/"
                    )
                    routes.append(
                        {
                            "method": dec.func.attr.upper(),
                            "path": route_path,
                            "fn": node.name,
                        }
                    )
    return {"routes": routes, "classes": classes}


def build_manifest(repo_root: Path) -> dict[str, Any]:
    tree: dict[str, list[str]] = {}
    routes: list[dict[str, str]] = []
    classes: list[dict[str, str]] = []

    for root_str, dirs, files in os.walk(repo_root):
        dirs[:] = sorted(
            d for d in dirs if d not in IGNORE_DIRS and not d.startswith(".")
        )
        rel_dir = Path(root_str).relative_to(repo_root).as_posix()
        valid: list[str] = []
        for fname in sorted(files):
            p = Path(root_str) / fname
            if p.suffix.lower() in ALLOWED_EXTS or fname in {
                "Dockerfile",
                "Makefile",
                "VERSION",
            }:
                valid.append(fname)
                if p.suffix == ".py":
                    info = _scan_python_ast(p)
                    rel_file = p.relative_to(repo_root).as_posix()
                    for r in info["routes"]:
                        routes.append({"file": rel_file, **r})
                    for c in info["classes"]:
                        classes.append({"file": rel_file, **c})
        if valid:
            tree[rel_dir] = valid

    return {
        "repo": repo_root.name,
        "generated_at": datetime.datetime.now(datetime.UTC).isoformat(),
        "tree": tree,
        "routes": routes[:250],
        "classes": classes[:250],
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Generate opt-in project_manifest.json."
    )
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--out", default="project_manifest.json")
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    manifest = build_manifest(root)
    out_path = Path(args.out) if Path(args.out).is_absolute() else root / args.out
    out_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(
        f"✅ Wrote {out_path} ({len(manifest['tree'])} dirs, {len(manifest['routes'])} routes)"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

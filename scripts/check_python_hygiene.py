#!/usr/bin/env python3
"""AST-based Python hygiene guard (promoted from ai_critic_gate.py + CUSM).

Checks:
  1. Bans `raise e` (re-raising caught exception variable without `from`).
  2. Bans silent `except: pass` / `except Exc: pass`.
  3. Bans `raise NotImplementedError` in production code (allows
     `@abstractmethod`, `Protocol` / `ABC` abstract methods, `tests/`, and
     lines marked with `# noqa: stub`).
"""

from __future__ import annotations

import argparse
import ast
import os
import re
import sys
from dataclasses import dataclass
from pathlib import Path

__version__ = "12.6.10"

SKIP_DIRS = {
    ".git",
    "node_modules",
    ".venv",
    "venv",
    "__pycache__",
    ".pytest_cache",
    ".mypy_cache",
    ".ruff_cache",
    "dist",
    "build",
    "migrations",
    "site-packages",
    ".faserf-template",
}

STUB_NOQA_RE = re.compile(r"#\s*noqa\s*:\s*[^\n]*\bstub\b", re.IGNORECASE)
MODEL_NOQA_RE = re.compile(r"#\s*noqa\s*:\s*[^\n]*\bmodel\b", re.IGNORECASE)
DEPRECATED_NOQA_RE = re.compile(r"#\s*noqa\s*:\s*[^\n]*\bdeprecated\b", re.IGNORECASE)


@dataclass(frozen=True)
class HygieneViolation:
    path: str
    line: int
    rule: str
    message: str

    def format(self) -> str:
        return f"{self.path}:{self.line}: [{self.rule}] {self.message}"


def _is_test_path(path: Path, repo_root: Path | None) -> bool:
    try:
        rel = path.resolve().relative_to(repo_root.resolve()) if repo_root else path
    except ValueError:
        rel = path
    parts = {p.lower() for p in rel.parts[:-1]}
    name = path.name.lower()
    return (
        "tests" in parts
        or "test" in parts
        or name.startswith("test_")
        or name.endswith("_test.py")
        or name == "conftest.py"
    )


def _is_abstract_decorator(dec: ast.expr) -> bool:
    if isinstance(dec, ast.Name):
        return dec.id == "abstractmethod"
    if isinstance(dec, ast.Attribute):
        return dec.attr == "abstractmethod"
    return False


def _is_protocol_or_abc_base(base: ast.expr) -> bool:
    if isinstance(base, ast.Name):
        return base.id in {"Protocol", "ABC"}
    if isinstance(base, ast.Attribute):
        return base.attr in {"Protocol", "ABC"}
    if isinstance(base, ast.Subscript):
        return _is_protocol_or_abc_base(base.value)
    return False


def _collect_allowed_not_impl_lines(tree: ast.AST) -> set[int]:
    """Return line numbers of `raise NotImplementedError` allowed by context."""
    allowed: set[int] = set()

    def mark_func(fn: ast.FunctionDef | ast.AsyncFunctionDef) -> None:
        for node in ast.walk(fn):
            if isinstance(node, ast.Raise):
                allowed.add(node.lineno)

    for node in ast.walk(tree):
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef)):
            if any(_is_abstract_decorator(d) for d in node.decorator_list):
                mark_func(node)
        elif isinstance(node, ast.ClassDef):
            if any(_is_protocol_or_abc_base(b) for b in node.bases):
                for item in node.body:
                    if isinstance(item, (ast.FunctionDef, ast.AsyncFunctionDef)):
                        mark_func(item)
    return allowed


def _is_not_implemented_raise(node: ast.Raise) -> bool:
    exc = node.exc
    if exc is None:
        return False
    if isinstance(exc, ast.Name) and exc.id == "NotImplementedError":
        return True
    if (
        isinstance(exc, ast.Call)
        and isinstance(exc.func, ast.Name)
        and exc.func.id == "NotImplementedError"
    ):
        return True
    return False


def _check_handler_raise(
    handler: ast.ExceptHandler,
    rel_str: str,
) -> list[HygieneViolation]:
    if not handler.name:
        return []
    found: list[HygieneViolation] = []
    # Do not recurse into nested ExceptHandlers with the same shadowed name
    stack: list[ast.AST] = list(handler.body)
    while stack:
        node = stack.pop()
        if isinstance(node, ast.ExceptHandler) and node.name == handler.name:
            continue
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)):
            continue
        if (
            isinstance(node, ast.Raise)
            and node.cause is None
            and isinstance(node.exc, ast.Name)
            and node.exc.id == handler.name
        ):
            found.append(
                HygieneViolation(
                    path=rel_str,
                    line=node.lineno,
                    rule="no-bare-reraise",
                    message=(
                        f"'raise {handler.name}' loses traceback; "
                        f"use 'raise' or 'raise ... from {handler.name}'."
                    ),
                )
            )
        stack.extend(ast.iter_child_nodes(node))
    return found


def _check_extra_runtime_rules(
    node: ast.AST,
    rel_str: str,
    lines: list[str],
    *,
    skip_prod_rules: bool,
) -> list[HygieneViolation]:
    if skip_prod_rules:
        return []
    out: list[HygieneViolation] = []
    if isinstance(node, ast.ImportFrom) and node.module == "pychromecast.discovery":
        for alias in node.names:
            if alias.name == "discover_chromecasts":
                line_txt = lines[node.lineno - 1] if 0 < node.lineno <= len(lines) else ""
                if not DEPRECATED_NOQA_RE.search(line_txt):
                    out.append(
                        HygieneViolation(
                            path=rel_str,
                            line=node.lineno,
                            rule="no-deprecated-pychromecast-discovery",
                            message="Use CastBrowser instead of deprecated pychromecast.discovery.discover_chromecasts.",
                        )
                    )
    elif isinstance(node, ast.Call):
        line_txt = lines[node.lineno - 1] if 0 < node.lineno <= len(lines) else ""
        if (
            isinstance(node.func, ast.Attribute)
            and node.func.attr == "getenv"
            and len(node.args) >= 2
            and isinstance(node.args[0], ast.Constant)
            and node.args[0].value == "HUB_SUMMARY_MODEL"
            and isinstance(node.args[1], ast.Constant)
            and node.args[1].value == "fast"
            and not MODEL_NOQA_RE.search(line_txt)
        ):
            out.append(
                HygieneViolation(
                    path=rel_str,
                    line=node.lineno,
                    rule="no-bare-fast-omniroute-model",
                    message="Use 'auto/fast' instead of bare 'fast' (image-generation model) for HUB_SUMMARY_MODEL.",
                )
            )
        for kw in node.keywords:
            if (
                kw.arg in {"model", "default_model"}
                and isinstance(kw.value, ast.Constant)
                and kw.value.value == "fast"
                and not MODEL_NOQA_RE.search(line_txt)
            ):
                out.append(
                    HygieneViolation(
                        path=rel_str,
                        line=node.lineno,
                        rule="no-bare-fast-omniroute-model",
                        message=f"Use 'auto/fast' instead of bare 'fast' for {kw.arg}= (OmniRoute rejects 'fast' on chat endpoints).",
                    )
                )
    return out


def check_file(
    path: Path,
    *,
    repo_root: Path | None = None,
    check_tests_for_stubs: bool = False,
) -> list[HygieneViolation]:
    """Scan a single Python source file and return hygiene violations."""
    try:
        raw = path.read_text(encoding="utf-8", errors="replace")
    except OSError as exc:
        return [
            HygieneViolation(
                path=path.as_posix(),
                line=1,
                rule="read-error",
                message=f"Could not read file: {exc}",
            )
        ]

    try:
        rel_str = (
            path.resolve().relative_to(repo_root.resolve()).as_posix()
            if repo_root
            else path.as_posix()
        )
    except ValueError:
        rel_str = path.as_posix()

    try:
        tree = ast.parse(raw, filename=rel_str)
    except SyntaxError as exc:
        if "multiple exception types must be parenthesized" in (exc.msg or ""):
            rewritten = re.sub(
                r"^([ \t]*except\s+)([^():\n]+,[^():\n]+?)(:.*)$",
                lambda m: f"{m.group(1)}({m.group(2).strip()}){m.group(3)}",
                raw,
                flags=re.MULTILINE,
            )
            if rewritten != raw:
                try:
                    tree = ast.parse(rewritten, filename=rel_str)
                except SyntaxError as retry_exc:
                    return [
                        HygieneViolation(
                            path=rel_str,
                            line=retry_exc.lineno or 1,
                            rule="syntax-error",
                            message=str(retry_exc.msg),
                        )
                    ]
            else:
                return [
                    HygieneViolation(
                        path=rel_str,
                        line=exc.lineno or 1,
                        rule="syntax-error",
                        message=str(exc.msg),
                    )
                ]
        else:
            return [
                HygieneViolation(
                    path=rel_str,
                    line=exc.lineno or 1,
                    rule="syntax-error",
                    message=str(exc.msg),
                )
            ]

    lines = raw.splitlines()
    violations: list[HygieneViolation] = []
    skip_stubs = (not check_tests_for_stubs) and _is_test_path(path, repo_root)
    allowed_not_impl = _collect_allowed_not_impl_lines(tree)

    for node in ast.walk(tree):
        violations.extend(
            _check_extra_runtime_rules(node, rel_str, lines, skip_prod_rules=skip_stubs)
        )
        if isinstance(node, ast.ExceptHandler):
            if len(node.body) == 1 and isinstance(node.body[0], ast.Pass):
                violations.append(
                    HygieneViolation(
                        path=rel_str,
                        line=node.lineno,
                        rule="no-silent-except-pass",
                        message="Silent 'except: pass' is forbidden; log or handle explicitly.",
                    )
                )
            violations.extend(_check_handler_raise(node, rel_str))
        elif (
            not skip_stubs
            and isinstance(node, ast.Raise)
            and _is_not_implemented_raise(node)
            and node.lineno not in allowed_not_impl
        ):
            line_txt = lines[node.lineno - 1] if 0 < node.lineno <= len(lines) else ""
            if not STUB_NOQA_RE.search(line_txt):
                violations.append(
                    HygieneViolation(
                        path=rel_str,
                        line=node.lineno,
                        rule="no-not-implemented",
                        message=(
                            "Production 'raise NotImplementedError' is forbidden "
                            "(use @abstractmethod, Protocol, or '# noqa: stub')."
                        ),
                    )
                )

    violations.sort(key=lambda v: (v.line, v.rule))
    return violations


def collect_python_files(repo_root: Path, targets: list[str]) -> list[Path]:
    """Collect Python files from explicit paths or the whole repository."""
    if targets:
        found: list[Path] = []
        for raw_t in targets:
            p = Path(raw_t)
            if not p.is_absolute():
                p = repo_root / p
            if p.is_file() and p.suffix == ".py":
                found.append(p)
            elif p.is_dir():
                found.extend(collect_python_files(p, []))
        return sorted(set(found))

    files: list[Path] = []
    for root_str, dirs, filenames in os.walk(repo_root, followlinks=False):
        dirs[:] = sorted(d for d in dirs if d not in SKIP_DIRS)
        for fname in sorted(filenames):
            if fname.endswith(".py"):
                files.append(Path(root_str) / fname)
    return files


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="AST guard: no raise e, except: pass, or NotImplementedError."
    )
    parser.add_argument("--repo-root", default=".", help="Repository root directory")
    parser.add_argument(
        "--check-tests-for-stubs",
        action="store_true",
        help="Check test files for stubs",
    )
    parser.add_argument("paths", nargs="*", help="Optional files/dirs to scan")
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    files = collect_python_files(root, args.paths)
    all_violations = [
        v
        for path in files
        for v in check_file(
            path, repo_root=root, check_tests_for_stubs=args.check_tests_for_stubs
        )
    ]
    if all_violations:
        print(
            f"❌ Python Hygiene FAIL ({len(all_violations)} violation(s) across {len(files)} file(s)):"
        )
        for v in all_violations:
            print(f"  - {v.format()}")
        return 1
    print(f"✅ Python Hygiene PASS ({len(files)} Python file(s) scanned)")
    return 0


if __name__ == "__main__":
    sys.exit(main())

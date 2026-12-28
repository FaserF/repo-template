#!/usr/bin/env python3
"""Targeted pre-push compile/typecheck gate mapping changed paths to affected stacks.

Emergency bypass: set ``FASERF_SKIP_PREPUSH_COMPILE=1`` (``--no-verify`` remains blocked).
"""

from __future__ import annotations

import argparse
import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from pathlib import Path

__version__ = "12.4.2"

_INCLUDE_BLOCK_RE = re.compile(r"\binclude\s*\(([\s\S]*?)\)")
_MODULE_RE = re.compile(r'":([a-zA-Z0-9_:-]+)"')
_FE_DIRS = (".", "web", "frontend", "admin", "panel")
_FE_EXTS = (".ts", ".tsx", ".js", ".jsx", ".mjs", ".css")


def _detect_base_branch(repo_root: Path) -> str:
    for cand in ("origin/main", "origin/master", "main", "master"):
        res = subprocess.run(
            ["git", "rev-parse", "--verify", cand],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode == 0:
            return cand
    return "HEAD~1"


def get_changed_files(repo_root: Path, base: str | None = None) -> list[str]:
    files: set[str] = set()
    ref = base or _detect_base_branch(repo_root)
    for cmd in (
        ["git", "diff", "--name-only", "--diff-filter=ACMR", f"{ref}...HEAD"],
        ["git", "diff", "--name-only", "--diff-filter=ACMR", "HEAD"],
    ):
        res = subprocess.run(cmd, cwd=repo_root, capture_output=True, text=True, check=False)
        if res.returncode == 0:
            for line in res.stdout.splitlines():
                rel = line.strip()
                if rel and (repo_root / rel).is_file():
                    files.add(rel)
    return sorted(files)


def _read_gradle_modules(settings_path: Path) -> set[str]:
    text = settings_path.read_text(encoding="utf-8", errors="replace")
    modules: set[str] = set()
    for block in _INCLUDE_BLOCK_RE.finditer(text):
        for m in _MODULE_RE.finditer(block.group(1)):
            modules.add(m.group(1))
    return modules


def _gradle_tasks_for_module(repo_root: Path, module: str) -> list[str]:
    mod_dir = repo_root / module.replace(":", "/")
    build_file = mod_dir / "build.gradle.kts"
    if not build_file.is_file():
        build_file = mod_dir / "build.gradle"
    text = build_file.read_text(encoding="utf-8", errors="replace") if build_file.is_file() else ""
    is_android = "com.android." in text or "android {" in text
    has_standard = '"standard"' in text or "'standard'" in text
    if is_android and has_standard:
        return [f":{module}:compileStandardDebugKotlin", f":{module}:testStandardDebugUnitTest"]
    if is_android:
        return [f":{module}:compileDebugKotlin", f":{module}:testDebugUnitTest"]
    return [f":{module}:compileKotlin", f":{module}:test"]


def _plan_gradle(repo_root: Path, changed: list[str]) -> list[tuple[str, list[str], Path]]:
    settings = repo_root / "settings.gradle.kts"
    gradlew = repo_root / "gradlew"
    if not settings.is_file() or not gradlew.is_file():
        return []
    if not (os.environ.get("JAVA_HOME") or shutil.which("java")):
        print("prepush_compile_gate: SKIP gradle-compile-test (no JDK/JAVA_HOME in environment)")
        return []
    modules = _read_gradle_modules(settings)
    kt_java = [f for f in changed if f.endswith((".kt", ".kts", ".java", ".xml"))]
    if not kt_java:
        return []
    tasks: list[str] = []
    seen: set[str] = set()

    def _add(t: str) -> None:
        if t not in seen:
            seen.add(t)
            tasks.append(t)

    for rel in kt_java:
        parts = Path(rel).parts
        if len(parts) >= 2 and parts[0] in ("feature", "core"):
            mod = f"{parts[0]}:{parts[1]}"
            if mod in modules:
                for t in _gradle_tasks_for_module(repo_root, mod):
                    _add(t)
        elif parts[0] == "app" and "app" in modules:
            for t in _gradle_tasks_for_module(repo_root, "app"):
                _add(t)
        elif parts[0] == "desktop" and "app-desktop" in modules:
            _add(":app-desktop:compileKotlin")
    if not tasks:
        return []
    cmd_prefix = [str(gradlew)] if os.access(gradlew, os.X_OK) else ["sh", str(gradlew)]
    return [("gradle-compile-test", [*cmd_prefix, "--no-daemon", *tasks], repo_root)]


def _plan_frontend(repo_root: Path, changed: list[str]) -> list[tuple[str, list[str], Path]]:
    npm = shutil.which("npm")
    if not npm:
        return []
    plan: list[tuple[str, list[str], Path]] = []
    for rel_dir in _FE_DIRS:
        fe_dir = repo_root if rel_dir == "." else repo_root / rel_dir
        pkg_json = fe_dir / "package.json"
        if not pkg_json.is_file() or not (fe_dir / "node_modules").is_dir():
            continue
        prefix = "" if rel_dir == "." else f"{rel_dir}/"
        hit = any(
            f.endswith(_FE_EXTS) and (rel_dir == "." and "/" not in f or f.startswith(prefix))
            for f in changed
        )
        if not hit:
            continue
        try:
            scripts = (json.loads(pkg_json.read_text(encoding="utf-8")) or {}).get("scripts") or {}
        except (OSError, ValueError):
            continue
        if isinstance(scripts, dict) and "typecheck" in scripts:
            plan.append((f"typecheck ({rel_dir})", [npm, "run", "typecheck"], fe_dir))
        if isinstance(scripts, dict) and "lint" in scripts:
            plan.append((f"lint ({rel_dir})", [npm, "run", "lint"], fe_dir))
    return plan


def _plan_python(repo_root: Path, changed: list[str]) -> list[tuple[str, list[str], Path]]:
    py_files = [f for f in changed if f.endswith(".py") and (repo_root / f).is_file()]
    if not py_files:
        return []
    plan: list[tuple[str, list[str], Path]] = []
    if shutil.which("ruff"):
        plan.append(
            (
                "ruff-check",
                ["ruff", "check", "--select", "E,F,W,I,UP", "--ignore", "E501,C901", *py_files],
                repo_root,
            )
        )
    test_dirs: list[str] = []
    for rel in py_files:
        parts = Path(rel).parts
        if len(parts) >= 2 and parts[0] == "packages" and (repo_root / "packages" / parts[1] / "tests").is_dir():
            cand = f"packages/{parts[1]}/tests"
        elif parts[0] == "server" and (repo_root / "server" / "tests").is_dir():
            cand = "server/tests"
        elif (repo_root / "tests").is_dir():
            cand = "tests"
        else:
            continue
        if cand not in test_dirs:
            test_dirs.append(cand)
    if test_dirs:
        plan.append(("pytest", [sys.executable, "-m", "pytest", "-q", *test_dirs], repo_root))
    return plan


def _plan_rust(repo_root: Path, changed: list[str]) -> list[tuple[str, list[str], Path]]:
    cargo = shutil.which("cargo")
    if not cargo:
        return []
    manifests: list[Path] = []
    for rel in changed:
        if not (rel.endswith(".rs") or rel.endswith("Cargo.toml")):
            continue
        cur = (repo_root / rel).parent
        while cur != repo_root.parent:
            mf = cur / "Cargo.toml"
            if mf.is_file():
                if mf not in manifests:
                    manifests.append(mf)
                break
            cur = cur.parent
    return [
        (f"cargo-check ({mf.parent.name})", [cargo, "check", "--manifest-path", str(mf)], repo_root)
        for mf in manifests
    ]


def _plan_go(repo_root: Path, changed: list[str]) -> list[tuple[str, list[str], Path]]:
    go_bin = shutil.which("go")
    if not go_bin or not any(f.endswith(".go") for f in changed) or not (repo_root / "go.mod").is_file():
        return []
    return [
        ("go-vet", [go_bin, "vet", "./..."], repo_root),
        ("go-test", [go_bin, "test", "-short", "./..."], repo_root),
    ]


def plan_compile_checks(repo_root: Path, changed: list[str]) -> list[tuple[str, list[str], Path]]:
    """Map changed relative paths to targeted compile/typecheck/test commands."""
    return [
        *_plan_gradle(repo_root, changed),
        *_plan_frontend(repo_root, changed),
        *_plan_python(repo_root, changed),
        *_plan_rust(repo_root, changed),
        *_plan_go(repo_root, changed),
    ]


def self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        (root / "gradlew").write_text("#!/bin/sh\n", encoding="utf-8")
        (root / "settings.gradle.kts").write_text('include(\n ":app",\n ":feature:demo",\n ":app-desktop",\n)\n', encoding="utf-8")
        (root / "feature" / "demo").mkdir(parents=True)
        (root / "feature" / "demo" / "build.gradle.kts").write_text('plugins { id("com.android.library") }\n', encoding="utf-8")
        (root / "desktop").mkdir()
        (root / "app").mkdir()
        (root / "app" / "build.gradle.kts").write_text('plugins { id("com.android.application") }\nproductFlavors { create("standard") {} }\n', encoding="utf-8")
        (root / "server" / "tests").mkdir(parents=True)
        (root / "server" / "api.py").write_text("x = 1\n", encoding="utf-8")

        orig_java_home = os.environ.get("JAVA_HOME")
        os.environ["JAVA_HOME"] = str(root)
        try:
            plan = plan_compile_checks(
                root,
                ["feature/demo/Main.kt", "desktop/App.kt", "app/Main.kt", "server/api.py"],
            )
        finally:
            if orig_java_home is None:
                os.environ.pop("JAVA_HOME", None)
            else:
                os.environ["JAVA_HOME"] = orig_java_home
        names = [n for n, _, _ in plan]
        assert "gradle-compile-test" in names, names
        gradle_cmd = next(cmd for n, cmd, _ in plan if n == "gradle-compile-test")
        assert ":feature:demo:compileDebugKotlin" in gradle_cmd, gradle_cmd
        assert ":app-desktop:compileKotlin" in gradle_cmd, gradle_cmd
        assert ":app:compileStandardDebugKotlin" in gradle_cmd, gradle_cmd
        assert "pytest" in names, names
    print("prepush_compile_gate.py self-test OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Targeted pre-push compile/typecheck gate.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--base", default=None)
    parser.add_argument("--files", nargs="*", default=None)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()
    if os.environ.get("FASERF_SKIP_PREPUSH_COMPILE") == "1":
        print("prepush_compile_gate: SKIPPED via FASERF_SKIP_PREPUSH_COMPILE=1")
        return 0

    root = Path(args.repo_root).resolve()
    changed = args.files if args.files is not None else get_changed_files(root, args.base)
    plan = plan_compile_checks(root, changed)
    if args.dry_run:
        if not plan:
            print("[DRY-RUN] No targeted compile checks required.")
        for label, cmd, cwd in plan:
            print(f"[DRY-RUN] {label} ({cwd}): {' '.join(cmd)}")
        return 0
    if not plan:
        print("prepush_compile_gate: PASS (no affected compile targets)")
        return 0

    for label, cmd, cwd in plan:
        t0 = time.monotonic()
        res = subprocess.run(cmd, cwd=cwd, check=False)
        dt = time.monotonic() - t0
        if res.returncode != 0:
            print(f"[FAIL] {label} ({dt:.1f}s, exit {res.returncode})", file=sys.stderr)
            return res.returncode
        print(f"[PASS] {label} ({dt:.1f}s)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

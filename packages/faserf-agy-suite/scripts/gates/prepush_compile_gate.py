#!/usr/bin/env python3
"""Targeted pre-push compile/typecheck/unit-test gate across all FaserF ecosystems.

Emergency bypass: set ``FASERF_SKIP_PREPUSH_COMPILE=1`` (``--no-verify`` remains blocked).
"""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path

__version__ = "12.6.10"

try:
    from scripts import gate_refs
    from scripts.prepush_planners import PlanItem, plan_compile_checks
    from scripts.repo_config import load_repo_config
except ImportError:
    import gate_refs  # type: ignore[import-not-found,no-redef]
    from prepush_planners import (  # type: ignore[import-not-found,no-redef]
        PlanItem,
        plan_compile_checks,
    )
    from repo_config import load_repo_config  # type: ignore[import-not-found,no-redef]


_SYSTEM_DIST_PACKAGES = frozenset(
    {
        "/usr/lib/python3/dist-packages",
        "/usr/local/lib/python3/dist-packages",
    }
)


_GIT_HOOK_ENV_VARS = (
    "GIT_DIR",
    "GIT_WORK_TREE",
    "GIT_INDEX_FILE",
    "GIT_COMMON_DIR",
    "GIT_OBJECT_DIRECTORY",
    "GIT_ALTERNATE_OBJECT_DIRECTORIES",
    "GIT_PREFIX",
)


def _clean_subprocess_env() -> dict[str, str]:
    env = dict(os.environ)
    for key in _GIT_HOOK_ENV_VARS:
        env.pop(key, None)
    if sys.prefix != sys.base_prefix and "PYTHONPATH" in env:
        kept = [
            p
            for p in env["PYTHONPATH"].split(os.pathsep)
            if p and p.rstrip("/") not in _SYSTEM_DIST_PACKAGES
        ]
        if kept:
            env["PYTHONPATH"] = os.pathsep.join(kept)
        else:
            env.pop("PYTHONPATH", None)
    return env


def get_changed_files(repo_root: Path, base: str | None = None) -> list[str]:
    files, _, _, _ = gate_refs.changed_files_for_push(repo_root, None, base)
    return files


def self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        root = Path(td)
        (root / "gradlew").write_text("#!/bin/sh\n", encoding="utf-8")
        (root / "settings.gradle.kts").write_text(
            'include(\n ":app",\n ":feature:demo",\n ":app-desktop",\n)\n'
            'project(":app-desktop").projectDir = file("desktop")\n',
            encoding="utf-8",
        )
        (root / "feature" / "demo").mkdir(parents=True)
        (root / "feature" / "demo" / "build.gradle.kts").write_text(
            'plugins { id("com.android.library") }\n', encoding="utf-8"
        )
        (root / "desktop").mkdir()
        (root / "desktop" / "build.gradle.kts").write_text(
            'plugins { kotlin("jvm") }\n', encoding="utf-8"
        )
        (root / "app").mkdir()
        (root / "app" / "build.gradle.kts").write_text(
            'plugins { id("com.android.application") }\n'
            'productFlavors { create("standard") {}; create("fullFleet") {} }\n',
            encoding="utf-8",
        )
        (root / "server" / "tests").mkdir(parents=True)
        (root / "server" / "tests" / "test_api.py").write_text(
            "def test_ok(): pass\n", encoding="utf-8"
        )
        (root / "server" / "api.py").write_text("x = 1\n", encoding="utf-8")
        orig_java = os.environ.get("JAVA_HOME")
        orig_android = os.environ.get("ANDROID_HOME")
        os.environ["JAVA_HOME"] = str(root)
        os.environ["ANDROID_HOME"] = str(root)
        try:
            plan = plan_compile_checks(
                root,
                [
                    "feature/demo/Main.kt",
                    "desktop/App.kt",
                    "app/Main.kt",
                    "server/api.py",
                ],
            )
        finally:
            if orig_java is None:
                os.environ.pop("JAVA_HOME", None)
            else:
                os.environ["JAVA_HOME"] = orig_java
            if orig_android is None:
                os.environ.pop("ANDROID_HOME", None)
            else:
                os.environ["ANDROID_HOME"] = orig_android
        names = [n for n, _, _ in plan]
        assert "gradle-compile-test" in names, names
        gcmd = next(cmd for n, cmd, _ in plan if n == "gradle-compile-test")
        assert ":feature:demo:testDebugUnitTest" in gcmd, gcmd
        assert ":app-desktop:test" in gcmd, gcmd
        assert ":app:testStandardDebugUnitTest" in gcmd, gcmd
        assert "pytest" in names, names
        pcmd = next(cmd for n, cmd, _ in plan if n == "pytest")
        assert "server/tests/test_api.py" in pcmd, pcmd
    print("prepush_compile_gate.py self-test OK")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Targeted pre-push compile/typecheck gate."
    )
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--base", default=None)
    parser.add_argument("--files", nargs="*", default=None)
    parser.add_argument("--stdin", action="store_true")
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)

    if args.self_test:
        return self_test()
    if os.environ.get("FASERF_SKIP_PREPUSH_COMPILE") == "1":
        print("prepush_compile_gate: SKIPPED via FASERF_SKIP_PREPUSH_COMPILE=1")
        return 0

    root = Path(args.repo_root).resolve()
    raw_cfg = load_repo_config(root)
    pf_cfg = (
        raw_cfg.get("preflight") if isinstance(raw_cfg.get("preflight"), dict) else {}
    )
    if pf_cfg.get("enabled") is False:
        print("prepush_compile_gate: disabled via repo config.")
        return 0

    if args.files is not None:
        changed, all_deletes, has_vtag = args.files, False, False
    else:
        push_refs = (
            gate_refs.parse_prepush_stdin(sys.stdin.read()) if args.stdin else None
        )
        changed, _, all_deletes, has_vtag = gate_refs.changed_files_for_push(
            root, push_refs, args.base
        )
    if all_deletes:
        print("prepush_compile_gate: PASS (branch/tag deletion only)")
        return 0
    skip_pats = pf_cfg.get("skip_paths") or pf_cfg.get("skip_ha_live_paths")
    if not has_vtag and gate_refs.all_paths_match(
        changed, skip_pats if isinstance(skip_pats, list) else None
    ):
        print("prepush_compile_gate: PASS (docs/lockfiles/tests-only push)")
        return 0

    skips: list[str] = []
    trailer_ok = gate_refs.head_has_verified_trailer(root)
    plan = plan_compile_checks(
        root, changed, skips=skips, trailer_verified=trailer_ok, cfg=pf_cfg
    )
    if args.dry_run:
        for s in skips:
            print(f"[SKIP] {s}")
        if not plan:
            print("[DRY-RUN] No targeted compile checks required.")
        for label, cmd, cwd in plan:
            print(f"[DRY-RUN] {label} ({cwd}): {' '.join(cmd)}")
        return 0
    for s in skips:
        print(f"[SKIP] {s}")
    if not plan:
        print("prepush_compile_gate: PASS (no affected compile targets)")
        return 0

    sub_env = _clean_subprocess_env()
    for label, cmd, cwd in plan:
        t0 = time.monotonic()
        res = subprocess.run(cmd, cwd=cwd, env=sub_env, check=False)
        dt = time.monotonic() - t0
        if res.returncode != 0:
            print(f"[FAIL] {label} ({dt:.1f}s, exit {res.returncode})", file=sys.stderr)
            return res.returncode
        print(f"[PASS] {label} ({dt:.1f}s)")
    return 0


__all__ = ["PlanItem", "get_changed_files", "main", "plan_compile_checks", "self_test"]

if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Cross-platform local preflight runner (Windows & Linux) matching CI tiers.

Usage:
    python scripts/preflight.py --tier short|normal|full
"""

from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
from pathlib import Path

from ci_matrix_detect import detect_matrix

__version__ = "12.7.7"


def _run(label: str, cmd: list[str], cwd: Path) -> bool:
    print(f"▶ {label}: {' '.join(cmd)}")
    res = subprocess.run(cmd, cwd=cwd, check=False)
    if res.returncode != 0:
        print(f"❌ FAIL: {label} (exit {res.returncode})")
        return False
    print(f"✅ PASS: {label}")
    return True


def _has_mypy_config(repo_root: Path) -> bool:
    if (repo_root / "mypy.ini").is_file():
        return True
    pyproj = repo_root / "pyproject.toml"
    return pyproj.is_file() and "[tool.mypy" in pyproj.read_text(
        encoding="utf-8", errors="ignore"
    )


def build_preflight_plan(
    repo_root: Path, tier: str, *, release: bool = False
) -> list[tuple[str, list[str], Path]]:
    matrix = detect_matrix(repo_root, requested_tier=tier)
    steps: list[tuple[str, list[str], Path]] = []

    fast_rel = repo_root / "scripts" / "release_fast_preflight.py"
    if not fast_rel.is_file():
        fast_rel = Path(__file__).resolve().parent / "release_fast_preflight.py"
    if fast_rel.is_file():
        steps.append(
            (
                "Release Fast Preflight",
                [sys.executable, str(fast_rel), "--repo-root", str(repo_root)],
                repo_root,
            )
        )

    enc = repo_root / "scripts" / "check_encoding.py"
    if enc.is_file():
        steps.append(
            (
                "UTF-8 Encoding Guard",
                [sys.executable, str(enc), "--self-test"],
                repo_root,
            )
        )

    if matrix["is_python"] and shutil.which("ruff"):
        steps.append(
            (
                "Ruff Lint",
                [
                    "ruff",
                    "check",
                    "--select",
                    "E,F,W,I,UP",
                    "--ignore",
                    "E501,C901",
                    ".",
                ],
                repo_root,
            )
        )
    hygiene = repo_root / "scripts" / "check_python_hygiene.py"
    if matrix["is_python"] and hygiene.is_file():
        steps.append(
            (
                "Python Hygiene Guard",
                [sys.executable, str(hygiene), "--repo-root", str(repo_root)],
                repo_root,
            )
        )
    if (
        matrix["is_python"]
        and _has_mypy_config(repo_root)
        and shutil.which("mypy")
        and (release or tier == "full")
    ):
        targets = [d for d in ("custom_components", "scripts", "src") if (repo_root / d).is_dir()]
        if targets:
            steps.append(("Mypy Type Check", ["mypy", *targets], repo_root))
    if matrix["is_python"] and (repo_root / "tests").is_dir():
        pytest_cmd = [sys.executable, "-m", "pytest", "tests/"]
        if tier == "short":
            pytest_cmd += ["-q", "--maxfail=3"]
        else:
            pytest_cmd += ["-v"]
        steps.append(("Pytest", pytest_cmd, repo_root))

    if matrix["is_go"] and shutil.which("go"):
        steps.append(("Go Vet", ["go", "vet", "./..."], repo_root))
        go_cmd = (
            ["go", "test", "-short", "./..."]
            if tier == "short"
            else ["go", "test", "-race", "./..."]
        )
        steps.append(("Go Test", go_cmd, repo_root))

    if matrix["is_dotnet"] and shutil.which("dotnet"):
        steps.append((".NET Build", ["dotnet", "build", "-c", "Release"], repo_root))
        if tier != "short":
            steps.append(
                (
                    ".NET Test",
                    ["dotnet", "test", "-c", "Release", "--no-build"],
                    repo_root,
                )
            )

    if matrix["is_flutter"] and shutil.which("flutter"):
        steps.append(
            ("Flutter Analyze", ["flutter", "analyze", "--fatal-infos"], repo_root)
        )
        if tier != "short" and (repo_root / "test").is_dir():
            steps.append(("Flutter Test", ["flutter", "test"], repo_root))

    npm = shutil.which("npm")
    if matrix["is_node"] and npm:
        for fe in matrix["frontend_dirs"]:
            fe_dir = repo_root if fe["dir"] == "." else repo_root / fe["dir"]
            if fe["has_typecheck"]:
                steps.append(
                    (f"Typecheck ({fe['dir']})", [npm, "run", "typecheck"], fe_dir)
                )
            if fe["has_lint"]:
                steps.append((f"Lint ({fe['dir']})", [npm, "run", "lint"], fe_dir))
            if tier != "short" and fe["has_test"]:
                steps.append((f"Test ({fe['dir']})", [npm, "test"], fe_dir))
            if tier != "short" and fe["has_build"]:
                steps.append((f"Build ({fe['dir']})", [npm, "run", "build"], fe_dir))

    ux = repo_root / "scripts" / "test_ux_compliance.mjs"
    if tier != "short" and matrix["is_node"] and ux.is_file() and shutil.which("node"):
        cmd = ["node", str(ux), "--dir", str(repo_root)]
        if tier == "full" and matrix["testing"]["pwa_check"]:
            cmd.append("--check-pwa")
        steps.append(("UX Compliance", cmd, repo_root))

    return steps


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Run local FaserF preflight checks.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--tier", default="normal", choices=["short", "normal", "full"])
    parser.add_argument("--release", action="store_true", help="Include release invariants and mypy")
    parser.add_argument("--dry-run", action="store_true")
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    eff_tier = "full" if args.release and args.tier == "normal" else args.tier
    plan = build_preflight_plan(root, eff_tier, release=args.release)
    if args.dry_run:
        for label, cmd, cwd in plan:
            print(f"[DRY-RUN] {label} ({cwd}): {' '.join(cmd)}")
        return 0

    for label, cmd, cwd in plan:
        if not _run(label, cmd, cwd):
            return 1
    print(f"🎉 Preflight PASS (tier={args.tier}, checks={len(plan)})")
    return 0


if __name__ == "__main__":
    sys.exit(main())

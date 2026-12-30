#!/usr/bin/env python3
"""Language-specific targeted compile/test planners for prepush_compile_gate.py."""

from __future__ import annotations

import json
import os
import shlex
import shutil
import sys
from pathlib import Path
from typing import Any

__version__ = "12.6.10"

try:
    from scripts import ci_affected_gradle
except ImportError:
    import ci_affected_gradle  # type: ignore[import-not-found,no-redef]

_FE_BASE_DIRS = (".", "web", "frontend", "admin", "panel")
_FE_EXTS = (".ts", ".tsx", ".js", ".jsx", ".mjs", ".css")
_PY_FALLBACK_TRIGGERS = (
    "pyproject.toml",
    "conftest.py",
    "requirements.txt",
    "requirements_test.txt",
    "setup.cfg",
)

PlanItem = tuple[str, list[str], Path]


def _detect_pkg_manager(fe_dir: Path, repo_root: Path) -> str:
    for d in (fe_dir, repo_root):
        if (d / "pnpm-lock.yaml").is_file() and shutil.which("pnpm"):
            return "pnpm"
        if (d / "yarn.lock").is_file() and shutil.which("yarn"):
            return "yarn"
    return "npm"


def _discover_fe_dirs(repo_root: Path) -> list[str]:
    dirs = list(_FE_BASE_DIRS)
    for parent in ("apps", "packages"):
        pdir = repo_root / parent
        if pdir.is_dir():
            for child in sorted(pdir.iterdir()):
                if child.is_dir() and (child / "package.json").is_file():
                    dirs.append(f"{parent}/{child.name}")
    return dirs


def _plan_gradle(
    repo_root: Path, changed: list[str], skips: list[str]
) -> list[PlanItem]:
    settings = repo_root / "settings.gradle.kts"
    gradlew = repo_root / "gradlew"
    if not settings.is_file() or not gradlew.is_file():
        return []
    kt_java = [f for f in changed if f.endswith((".kt", ".kts", ".java", ".xml"))]
    if not kt_java:
        return []
    if not (os.environ.get("JAVA_HOME") or shutil.which("java")):
        skips.append("gradle-compile-test: JAVA_HOME/java missing")
        return []

    modules = ci_affected_gradle.parse_gradle_graph(repo_root)
    seeds: set[str] = set()
    for rel in kt_java:
        mod = ci_affected_gradle._match_module(rel, modules)
        if mod:
            seeds.add(mod)
        elif rel.startswith("desktop/") and "app-desktop" in modules:
            seeds.add("app-desktop")
    if not seeds:
        return []
    affected = ci_affected_gradle._reverse_dependents(modules, seeds)
    tasks: list[str] = []
    seen: set[str] = set()
    for mod in sorted(affected):
        info = modules.get(mod)
        if not info:
            continue
        mod_tasks = list(info.test_tasks)
        if mod == "app-desktop" and not mod_tasks:
            mod_tasks = [":app-desktop:compileKotlin"]
        for t in mod_tasks:
            if t not in seen:
                seen.add(t)
                tasks.append(t)
    if not tasks:
        return []
    needs_android = any(
        k in t for t in tasks for k in ("DebugUnitTest", "AndroidTest", "DebugKotlin")
    )
    local_props = repo_root / "local.properties"
    has_android_sdk = bool(
        os.environ.get("ANDROID_HOME")
        or os.environ.get("ANDROID_SDK_ROOT")
        or (
            local_props.is_file()
            and "sdk.dir=" in local_props.read_text(encoding="utf-8", errors="ignore")
        )
    )
    if needs_android and not has_android_sdk:
        skips.append("gradle-compile-test: ANDROID_HOME/sdk.dir missing")
        return []
    cmd_prefix = [str(gradlew)] if os.access(gradlew, os.X_OK) else ["sh", str(gradlew)]
    daemon = ["--no-daemon"] if os.environ.get("CI", "").lower() == "true" else []
    return [("gradle-compile-test", [*cmd_prefix, *daemon, *tasks], repo_root)]


def _plan_frontend(
    repo_root: Path, changed: list[str], skips: list[str]
) -> list[PlanItem]:
    plan: list[PlanItem] = []
    for rel_dir in _discover_fe_dirs(repo_root):
        fe_dir = repo_root if rel_dir == "." else repo_root / rel_dir
        pkg_json = fe_dir / "package.json"
        if not pkg_json.is_file():
            continue
        prefix = "" if rel_dir == "." else f"{rel_dir}/"
        hit = any(
            f.endswith(_FE_EXTS)
            and ((rel_dir == "." and "/" not in f) or f.startswith(prefix))
            for f in changed
        )
        if not hit:
            continue
        if (
            not (fe_dir / "node_modules").is_dir()
            and not (repo_root / "node_modules").is_dir()
        ):
            skips.append(f"frontend ({rel_dir}): node_modules missing")
            continue
        pm = _detect_pkg_manager(fe_dir, repo_root)
        pm_bin = shutil.which(pm)
        if not pm_bin:
            skips.append(f"frontend ({rel_dir}): {pm} missing")
            continue
        try:
            data = json.loads(pkg_json.read_text(encoding="utf-8")) or {}
            scripts = data.get("scripts") or {}
        except OSError, ValueError:
            continue
        if isinstance(scripts, dict) and "typecheck" in scripts:
            plan.append(
                (f"typecheck ({rel_dir})", [pm_bin, "run", "typecheck"], fe_dir)
            )
        elif (fe_dir / "tsconfig.json").is_file() and shutil.which("npx"):
            plan.append(
                (f"tsc ({rel_dir})", ["npx", "--no-install", "tsc", "--noEmit"], fe_dir)
            )
        if isinstance(scripts, dict) and "lint" in scripts:
            plan.append((f"lint ({rel_dir})", [pm_bin, "run", "lint"], fe_dir))
    return plan


def _map_python_tests(repo_root: Path, py_files: list[str]) -> list[str]:
    if len(py_files) > 5 or any(
        Path(f).name in _PY_FALLBACK_TRIGGERS for f in py_files
    ):
        dirs: list[str] = []
        for rel in py_files:
            parts = Path(rel).parts
            if (
                len(parts) >= 2
                and parts[0] == "packages"
                and (repo_root / "packages" / parts[1] / "tests").is_dir()
            ):
                cand = f"packages/{parts[1]}/tests"
            elif parts[0] == "server" and (repo_root / "server" / "tests").is_dir():
                cand = "server/tests"
            elif (repo_root / "tests").is_dir():
                cand = "tests"
            else:
                continue
            if cand not in dirs:
                dirs.append(cand)
        return dirs

    matched: list[str] = []
    for rel in py_files:
        p = Path(rel)
        if p.name.startswith("test_") and (repo_root / rel).is_file():
            matched.append(rel)
            continue
        stem = p.stem
        roots = [repo_root / "tests"]
        if len(p.parts) >= 2 and p.parts[0] == "packages":
            roots.insert(0, repo_root / "packages" / p.parts[1] / "tests")
        elif p.parts[0] == "server":
            roots.insert(0, repo_root / "server" / "tests")
        for troot in roots:
            if not troot.is_dir():
                continue
            for cand in sorted(troot.rglob(f"test_*{stem}*.py")):
                crel = cand.relative_to(repo_root).as_posix()
                if crel not in matched:
                    matched.append(crel)
    return matched


def _plan_python(
    repo_root: Path,
    changed: list[str],
    skips: list[str],
    *,
    trailer_verified: bool = False,
) -> list[PlanItem]:
    py_files = [f for f in changed if f.endswith(".py") and (repo_root / f).is_file()]
    cfg_hit = any(Path(f).name in _PY_FALLBACK_TRIGGERS for f in changed)
    if not py_files and not cfg_hit:
        return []
    plan: list[PlanItem] = []
    if py_files and not trailer_verified:
        if shutil.which("ruff"):
            plan.append(
                (
                    "ruff-check",
                    [
                        "ruff",
                        "check",
                        "--select",
                        "E,F,W,I,UP",
                        "--ignore",
                        "E501,C901",
                        *py_files,
                    ],
                    repo_root,
                )
            )
        else:
            skips.append("ruff-check: ruff missing")
    targets = _map_python_tests(repo_root, py_files if py_files else changed)
    if targets:
        grouped: dict[str, list[str]] = {}
        for t in targets:
            parts = Path(t).parts
            if len(parts) >= 3 and parts[0] == "packages" and parts[2] == "tests":
                key = f"packages/{parts[1]}/tests"
            elif parts[0] == "server":
                key = "server/tests"
            else:
                key = "tests"
            grouped.setdefault(key, []).append(t)
        is_ha_repo = (repo_root / "custom_components").is_dir()
        pytest_plugin_args = [] if is_ha_repo else ["-p", "no:homeassistant"]
        for key, group_targets in grouped.items():
            label = "pytest" if len(grouped) == 1 else f"pytest ({key})"
            plan.append(
                (
                    label,
                    [
                        sys.executable,
                        "-m",
                        "pytest",
                        *pytest_plugin_args,
                        "-q",
                        *group_targets,
                    ],
                    repo_root,
                )
            )
    return plan


def _plan_dotnet(
    repo_root: Path, changed: list[str], skips: list[str]
) -> list[PlanItem]:
    cs_hit = [f for f in changed if f.endswith((".cs", ".csproj", ".sln", ".props"))]
    if not cs_hit:
        return []
    dotnet = shutil.which("dotnet")
    if not dotnet:
        skips.append("dotnet-build: dotnet SDK missing")
        return []
    targets: list[Path] = []
    for rel in cs_hit:
        cur = (repo_root / rel).parent
        while cur != repo_root.parent:
            slns = sorted(cur.glob("*.sln"))
            projs = sorted(cur.glob("*.csproj"))
            pick = slns[0] if slns else (projs[0] if projs else None)
            if pick:
                if pick not in targets:
                    targets.append(pick)
                break
            cur = cur.parent
    return [
        (
            f"dotnet-build ({t.stem})",
            [dotnet, "build", "--no-restore", str(t)],
            repo_root,
        )
        for t in targets
    ]


def _plan_flutter(
    repo_root: Path, changed: list[str], skips: list[str]
) -> list[PlanItem]:
    if not (repo_root / "pubspec.yaml").is_file():
        return []
    dart_hit = [
        f
        for f in changed
        if f.endswith((".dart", ".yaml")) and f != ".github/repo-config.yml"
    ]
    if not dart_hit:
        return []
    flutter = shutil.which("flutter")
    if not flutter:
        skips.append("flutter-analyze: flutter SDK missing")
        return []
    plan: list[PlanItem] = [("flutter-analyze", [flutter, "analyze"], repo_root)]
    tests: list[str] = []
    for rel in dart_hit:
        if rel.startswith("test/") and rel.endswith("_test.dart"):
            tests.append(rel)
        elif rel.startswith("lib/") and rel.endswith(".dart"):
            cand = Path("test") / rel[4:].replace(".dart", "_test.dart")
            if (repo_root / cand).is_file():
                tests.append(cand.as_posix())
    if tests:
        plan.append(("flutter-test", [flutter, "test", *sorted(set(tests))], repo_root))
    return plan


def _plan_rust(repo_root: Path, changed: list[str], skips: list[str]) -> list[PlanItem]:
    rs_hit = [f for f in changed if f.endswith(".rs") or f.endswith("Cargo.toml")]
    if not rs_hit:
        return []
    cargo = shutil.which("cargo")
    if not cargo:
        skips.append("cargo-check: cargo missing")
        return []
    manifests: list[Path] = []
    for rel in rs_hit:
        cur = (repo_root / rel).parent
        while cur != repo_root.parent:
            mf = cur / "Cargo.toml"
            if mf.is_file():
                if mf not in manifests:
                    manifests.append(mf)
                break
            cur = cur.parent
    return [
        (
            f"cargo-check ({mf.parent.name})",
            [cargo, "check", "--manifest-path", str(mf)],
            repo_root,
        )
        for mf in manifests
    ]


def _plan_go(repo_root: Path, changed: list[str], skips: list[str]) -> list[PlanItem]:
    go_hit = [
        f for f in changed if f.endswith(".go") or Path(f).name in ("go.mod", "go.sum")
    ]
    if not go_hit or not (repo_root / "go.mod").is_file():
        return []
    go_bin = shutil.which("go")
    if not go_bin:
        skips.append("go-vet/test: go missing")
        return []
    pkgs = sorted(
        {
            f"./{Path(f).parent.as_posix()}" if "/" in f else "."
            for f in go_hit
            if f.endswith(".go")
        }
    )
    if not pkgs:
        pkgs = ["./..."]
    return [
        ("go-vet", [go_bin, "vet", *pkgs], repo_root),
        ("go-test", [go_bin, "test", "-short", *pkgs], repo_root),
    ]


def _plan_custom(repo_root: Path, cfg: dict[str, Any]) -> list[PlanItem]:
    cmds = cfg.get("compile_cmds")
    if not isinstance(cmds, list):
        return []
    return [
        (f"custom-{idx}", shlex.split(raw), repo_root)
        for idx, raw in enumerate(cmds, 1)
        if isinstance(raw, str) and raw.strip()
    ]


def plan_compile_checks(
    repo_root: Path,
    changed: list[str],
    *,
    skips: list[str] | None = None,
    trailer_verified: bool = False,
    cfg: dict[str, Any] | None = None,
) -> list[PlanItem]:
    """Map changed relative paths to targeted compile/typecheck/test commands."""
    notes = skips if skips is not None else []
    pf_cfg = cfg if cfg is not None else {}
    return [
        *_plan_gradle(repo_root, changed, notes),
        *_plan_frontend(repo_root, changed, notes),
        *_plan_python(repo_root, changed, notes, trailer_verified=trailer_verified),
        *_plan_dotnet(repo_root, changed, notes),
        *_plan_flutter(repo_root, changed, notes),
        *_plan_rust(repo_root, changed, notes),
        *_plan_go(repo_root, changed, notes),
        *_plan_custom(repo_root, pf_cfg),
    ]

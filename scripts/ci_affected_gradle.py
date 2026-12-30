#!/usr/bin/env python3
"""Changed-domain and Gradle dependency-graph test selector for CI.

Parses settings.gradle.kts and module build.gradle.kts files to compute the
transitive reverse-dependency closure of changed files, emitting GitHub Actions
outputs so workflows run only relevant jobs and Gradle unit test tasks.
"""

from __future__ import annotations

import argparse
import os
import pathlib
import re
import subprocess
import sys
import tempfile
from collections import deque
from dataclasses import dataclass, field

__version__ = "12.6.10"

INCLUDE_BLOCK_RE = re.compile(r"\binclude\s*\(([\s\S]*?)\)")
MODULE_NAME_RE = re.compile(r'":([a-zA-Z0-9_:-]+)"')
PROJECT_DIR_RE = re.compile(
    r'project\s*\(\s*":([a-zA-Z0-9_:-]+)"\s*\)\s*\.projectDir\s*=\s*file\s*\(\s*"([^"]+)"\s*\)'
)
PROJECT_DEP_RE = re.compile(r'project\s*\(\s*":([a-zA-Z0-9_:-]+)"\s*\)')
JVM_PLUGIN_RE = re.compile(
    r'(?:kotlin\s*\(\s*"jvm"\s*\)|id\s*\(\s*"org\.jetbrains\.kotlin\.jvm"\s*\)|id\s*\(\s*"java-library"\s*\))'
)

FULL_TRIGGER_FILES = frozenset(
    {
        "build.gradle.kts",
        "build.gradle",
        "settings.gradle.kts",
        "settings.gradle",
        "gradle.properties",
        "compose_stability.conf",
        ".github/workflows/build.yml",
        ".github/workflows/e2e.yml",
        ".github/workflows/release.yml",
    }
)
FULL_TRIGGER_PREFIXES = ("gradle/",)
DOC_IGNORE_PREFIXES = ("docs/", ".github/ISSUE_TEMPLATE/", "wallpapers/")
DOC_IGNORE_FILES = frozenset({"LICENSE", "THIRD_PARTY_NOTICES.md", ".gitignore"})


@dataclass
class ModuleInfo:
    name: str  # without leading colon, e.g. "feature:nexscore"
    rel_dir: str  # posix path relative to repo root, e.g. "feature/nexscore"
    deps: set[str] = field(default_factory=set)
    test_tasks: list[str] = field(default_factory=list)
    is_desktop: bool = False


def _strip_comments(text: str) -> str:
    text = re.sub(r"/\*[\s\S]*?\*/", "", text)
    return re.sub(r"//.*", "", text)


def _detect_test_tasks(mod_name: str, build_text: str) -> list[str]:
    clean = _strip_comments(build_text)
    if JVM_PLUGIN_RE.search(clean):
        return [f":{mod_name}:test"]
    has_standard = bool(re.search(r'"standard"', clean))
    has_full_fleet = bool(re.search(r'"fullFleet"', clean))
    if has_standard and has_full_fleet:
        return [
            f":{mod_name}:testStandardDebugUnitTest",
            f":{mod_name}:testFullFleetDebugUnitTest",
        ]
    return [f":{mod_name}:testDebugUnitTest"]


def parse_gradle_graph(repo_root: pathlib.Path) -> dict[str, ModuleInfo]:
    """Parse Gradle modules, directories, test tasks, and dependency edges."""
    settings = repo_root / "settings.gradle.kts"
    if not settings.is_file():
        return {}
    settings_text = _strip_comments(settings.read_text(encoding="utf-8", errors="replace"))
    dir_overrides: dict[str, str] = {
        m.group(1): m.group(2).replace("\\", "/").strip("/")
        for m in PROJECT_DIR_RE.finditer(settings_text)
    }
    modules: dict[str, ModuleInfo] = {}
    for block in INCLUDE_BLOCK_RE.finditer(settings_text):
        for match in MODULE_NAME_RE.finditer(block.group(1)):
            mod_name = match.group(1)
            rel_dir = dir_overrides.get(mod_name, mod_name.replace(":", "/"))
            build_file = repo_root / rel_dir / "build.gradle.kts"
            if not build_file.is_file():
                continue
            build_text = build_file.read_text(encoding="utf-8", errors="replace")
            clean_build = _strip_comments(build_text)
            deps = {d.group(1) for d in PROJECT_DEP_RE.finditer(clean_build)}
            is_desktop = mod_name == "app-desktop" or rel_dir.startswith("desktop/")
            modules[mod_name] = ModuleInfo(
                name=mod_name,
                rel_dir=rel_dir,
                deps=deps,
                test_tasks=_detect_test_tasks(mod_name, build_text),
                is_desktop=is_desktop,
            )
    return modules


def _reverse_dependents(modules: dict[str, ModuleInfo], seeds: set[str]) -> set[str]:
    rev: dict[str, set[str]] = {name: set() for name in modules}
    for name, info in modules.items():
        for dep in info.deps:
            if dep in rev:
                rev[dep].add(name)
    visited = set(seeds)
    queue: deque[str] = deque(seeds)
    while queue:
        cur = queue.popleft()
        for parent in rev.get(cur, ()):
            if parent not in visited:
                visited.add(parent)
                queue.append(parent)
    return visited


def _is_doc_only(path: str) -> bool:
    if path in DOC_IGNORE_FILES or path.endswith(".md"):
        return True
    return path.startswith(DOC_IGNORE_PREFIXES)


def _match_module(path: str, modules: dict[str, ModuleInfo]) -> str | None:
    best: str | None = None
    best_len = -1
    for name, info in modules.items():
        prefix = info.rel_dir + "/"
        if path.startswith(prefix) and len(prefix) > best_len:
            best = name
            best_len = len(prefix)
    return best


def _resolve_lint_tasks(ref_name: str, event_name: str, run_lint: bool) -> list[str]:
    if not run_lint:
        return []
    tasks = ["lintStandardRelease"]
    if ref_name == "refs/heads/main" or ref_name.startswith("refs/tags/v") or event_name == "workflow_call":
        tasks.append("lintFullFleetRelease")
    return tasks


def compute_affected(
    repo_root: pathlib.Path,
    changed_files: list[str],
    *,
    force_full: bool = False,
    enable_gradle: bool = True,
    ref_name: str = "",
    event_name: str = "",
) -> dict[str, str]:
    """Compute affected CI domains and Gradle test/lint tasks."""
    modules = parse_gradle_graph(repo_root) if enable_gradle else {}
    all_android_mods = sorted(m for m, info in modules.items() if not info.is_desktop)
    all_android_tasks = [t for m in all_android_mods for t in modules[m].test_tasks]

    def _full_result(reason: str) -> dict[str, str]:
        lint_tasks = _resolve_lint_tasks(ref_name, event_name, bool(all_android_mods))
        return {
            "is_full": "true",
            "reason": reason,
            "changed_modules": " ".join(all_android_mods),
            "run_fast_gates": "true",
            "run_android_checks": "true" if all_android_mods else "false",
            "run_android_apk": "true" if all_android_mods else "false",
            "run_android_lint": "true" if lint_tasks else "false",
            "run_desktop": "true" if (repo_root / "desktop").is_dir() else "false",
            "run_desktop_rust": "true" if (repo_root / "desktop" / "omnidesk").is_dir() else "false",
            "run_web": "true" if (repo_root / "web").is_dir() else "false",
            "run_server": "true" if (repo_root / "server").is_dir() else "false",
            "run_plugins": "true" if (repo_root / "plugins").is_dir() else "false",
            "run_e2e_android": "true" if all_android_mods else "false",
            "run_e2e_desktop": "true" if (repo_root / "desktop").is_dir() else "false",
            "run_e2e_web": "true" if ((repo_root / "web").is_dir() or (repo_root / "server").is_dir()) else "false",
            "gradle_test_tasks": " ".join(all_android_tasks),
            "gradle_lint_tasks": " ".join(lint_tasks),
        }

    norm_files = [f.strip().replace("\\", "/").lstrip("./") for f in changed_files if f.strip()]
    if force_full or ref_name.startswith("refs/tags/v") or event_name == "schedule":
        return _full_result("forced-full-or-release-or-schedule")
    if not norm_files:
        return _full_result("no-diff-available")

    if any(f in FULL_TRIGGER_FILES or f.startswith(FULL_TRIGGER_PREFIXES) for f in norm_files):
        return _full_result("root-build-or-workflow-changed")

    code_files = [f for f in norm_files if not _is_doc_only(f)]
    if not code_files:
        return {
            "is_full": "false",
            "reason": "docs-only",
            "changed_modules": "",
            "run_fast_gates": "false",
            "run_android_checks": "false",
            "run_android_apk": "false",
            "run_android_lint": "false",
            "run_desktop": "false",
            "run_desktop_rust": "false",
            "run_web": "false",
            "run_server": "false",
            "run_plugins": "false",
            "run_e2e_android": "false",
            "run_e2e_desktop": "false",
            "run_e2e_web": "false",
            "gradle_test_tasks": "",
            "gradle_lint_tasks": "",
        }

    seed_modules: set[str] = set()
    run_desktop = False
    run_desktop_rust = False
    run_web = False
    run_server = False
    run_plugins = False
    run_e2e_android = False
    run_e2e_desktop = False
    run_e2e_web = False
    android_fallback = False

    for path in code_files:
        mod = _match_module(path, modules)
        if mod is not None:
            seed_modules.add(mod)
            if modules[mod].is_desktop:
                run_desktop = True
                run_e2e_desktop = True
        elif path.startswith(("app/", "core/", "feature/")):
            android_fallback = True
        if path.startswith("desktop/"):
            run_desktop = True
            run_e2e_desktop = True
        if path.startswith("desktop/omnidesk/"):
            run_desktop_rust = True
        if path.startswith(("web/", "demo-site/")) or path in {
            "app-identity.json",
            "scripts/install_frontend_with_fallback.sh",
        }:
            run_web = True
            run_e2e_web = True
        if path.startswith("server/") or path in {"Dockerfile", "app-identity.json"}:
            run_server = True
            run_e2e_web = True
        if path.startswith("plugins/") or path in {
            "scripts/validate-plugins.py",
            "scripts/generate-plugin-changelog.py",
        }:
            run_plugins = True
        if path.startswith("e2e/flows/android/"):
            run_e2e_android = True
        elif path.startswith("e2e/flows/desktop/"):
            run_e2e_desktop = True
        elif path.startswith(("e2e/flows/common/", "e2e/fixtures/")):
            run_e2e_android = True
            run_e2e_desktop = True
            run_e2e_web = True
        if path == "scripts/check-16kb-alignment.py":
            android_fallback = True

    affected = set(all_android_mods) if android_fallback else _reverse_dependents(modules, seed_modules)
    if any(modules[m].is_desktop for m in affected if m in modules):
        run_desktop = True
        run_e2e_desktop = True
    affected_android = sorted(m for m in affected if m in modules and not modules[m].is_desktop)
    test_tasks = [t for m in affected_android for t in modules[m].test_tasks]
    run_android = bool(affected_android)
    lint_tasks = _resolve_lint_tasks(ref_name, event_name, run_android)
    if run_android:
        run_e2e_android = True

    return {
        "is_full": "false",
        "reason": f"scoped:{len(code_files)}-files",
        "changed_modules": " ".join(affected_android),
        "run_fast_gates": "true",
        "run_android_checks": "true" if run_android else "false",
        "run_android_apk": "true" if run_android else "false",
        "run_android_lint": "true" if lint_tasks else "false",
        "run_desktop": "true" if run_desktop else "false",
        "run_desktop_rust": "true" if run_desktop_rust else "false",
        "run_web": "true" if run_web else "false",
        "run_server": "true" if run_server else "false",
        "run_plugins": "true" if run_plugins else "false",
        "run_e2e_android": "true" if run_e2e_android else "false",
        "run_e2e_desktop": "true" if run_e2e_desktop else "false",
        "run_e2e_web": "true" if run_e2e_web else "false",
        "gradle_test_tasks": " ".join(test_tasks),
        "gradle_lint_tasks": " ".join(lint_tasks),
    }


def _git_changed_files(repo_root: pathlib.Path, base_sha: str) -> list[str]:
    if not base_sha or set(base_sha) == {"0"}:
        return []
    res = subprocess.run(
        ["git", "diff", "--name-only", base_sha, "HEAD"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if res.returncode != 0:
        return []
    return [line.strip().replace("\\", "/") for line in res.stdout.splitlines() if line.strip()]


def _run_self_test() -> int:
    with tempfile.TemporaryDirectory() as td:
        root = pathlib.Path(td)
        (root / "settings.gradle.kts").write_text(
            'include(":app", ":core:shared", ":feature:a", ":feature:b")\n'
            'include(":app-desktop")\n'
            'project(":app-desktop").projectDir = file("desktop/app")\n',
            encoding="utf-8",
        )
        for rel, body in (
            ("app/build.gradle.kts", 'productFlavors { create("standard"); create("fullFleet") }\ndependencies { implementation(project(":core:shared")); implementation(project(":feature:a")); implementation(project(":feature:b")) }'),
            ("core/shared/build.gradle.kts", 'plugins { kotlin("jvm") }'),
            ("feature/a/build.gradle.kts", 'dependencies { implementation(project(":core:shared")) }'),
            ("feature/b/build.gradle.kts", ""),
            ("desktop/app/build.gradle.kts", 'plugins { kotlin("jvm") }\ndependencies { implementation(project(":core:shared")) }'),
        ):
            p = root / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_text(body, encoding="utf-8")
        (root / "web").mkdir()
        out = compute_affected(root, ["feature/b/src/Foo.kt"])
        assert out["changed_modules"] == "app feature:b", out
        assert out["run_desktop"] == "false", out
        out2 = compute_affected(root, ["core/shared/src/Bar.kt"])
        assert out2["run_desktop"] == "true", out2
        assert "feature:a" in out2["changed_modules"] and "feature:b" not in out2["changed_modules"], out2
        out3 = compute_affected(root, ["web/src/App.tsx"])
        assert out3["run_android_checks"] == "false" and out3["run_web"] == "true", out3
    print("ci_affected_gradle self-test: ok")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Compute affected CI domains and Gradle test tasks.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--base-sha", default="")
    parser.add_argument("--changed-files", nargs="*", default=None)
    parser.add_argument("--force-full", action="store_true")
    parser.add_argument("--no-gradle", action="store_true")
    parser.add_argument("--ref-name", default=os.environ.get("GITHUB_REF", ""))
    parser.add_argument("--event-name", default=os.environ.get("GITHUB_EVENT_NAME", ""))
    parser.add_argument("--github-output", default=os.environ.get("GITHUB_OUTPUT", ""))
    parser.add_argument("--list-all", action="store_true")
    parser.add_argument("--self-test", action="store_true")
    args = parser.parse_args(argv)

    if args.self_test:
        return _run_self_test()

    repo_root = pathlib.Path(args.repo_root).resolve()
    if args.list_all:
        mods = parse_gradle_graph(repo_root)
        for name in sorted(mods):
            print(f":{name} -> {' '.join(mods[name].test_tasks)} (desktop={mods[name].is_desktop})")
        return 0

    changed = args.changed_files if args.changed_files is not None else _git_changed_files(repo_root, args.base_sha)
    result = compute_affected(
        repo_root,
        changed,
        force_full=args.force_full,
        enable_gradle=not args.no_gradle,
        ref_name=args.ref_name,
        event_name=args.event_name,
    )
    if args.github_output:
        with open(args.github_output, "a", encoding="utf-8") as fh:
            for key, val in result.items():
                fh.write(f"{key}={val}\n")
    for key, val in result.items():
        print(f"{key}={val}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

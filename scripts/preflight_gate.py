#!/usr/bin/env python3
"""Fast parallel pre-push gate for changed files across @FaserF repositories.

Reads optional ``preflight:`` settings from ``.github/repo-config.yml`` (or
legacy ``.github/hermes-repo.yml``). Runs checks in parallel via ThreadPoolExecutor
and prints one compact PASS/FAIL table.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import fnmatch
import shutil
import subprocess
import sys
import time
from dataclasses import dataclass
from pathlib import Path
from typing import Any

__version__ = "12.4.2"

DEFAULT_SKIP_HA_LIVE_PATHS = [
    "*.md",
    "docs/**",
    "tests/**",
    "translations/**",
    "strings.json",
    "*.lock",
    "package-lock.json",
    "CHANGELOG.md",
    "AGENTS.md",
]


@dataclass
class CheckResult:
    name: str
    ok: bool
    duration_s: float
    output: str = ""
    skipped: bool = False


def load_preflight_config(repo_root: Path) -> dict[str, Any]:
    """Load ``preflight:`` block from repo-config.yml or hermes-repo.yml."""
    try:
        from scripts.repo_config import load_repo_config
    except ImportError:
        from repo_config import load_repo_config  # type: ignore[import-not-found,no-redef]

    raw = load_repo_config(repo_root)
    pf = raw.get("preflight")
    return pf if isinstance(pf, dict) else {}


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


def get_changed_files(
    repo_root: Path, base: str | None = None, *, staged_only: bool = False
) -> list[str]:
    """Return changed relative paths vs base ref plus staged/unstaged files."""
    files: set[str] = set()
    if staged_only:
        cmds = [["git", "diff", "--cached", "--name-only", "--diff-filter=ACMR"]]
    else:
        ref = base or _detect_base_branch(repo_root)
        cmds = [
            ["git", "diff", "--name-only", "--diff-filter=ACMR", f"{ref}...HEAD"],
            ["git", "diff", "--name-only", "--diff-filter=ACMR", "HEAD"],
            ["git", "ls-files", "--others", "--exclude-standard"],
        ]
    for cmd in cmds:
        res = subprocess.run(
            cmd, cwd=repo_root, capture_output=True, text=True, check=False
        )
        if res.returncode == 0:
            for line in res.stdout.splitlines():
                line = line.strip()
                if line and (repo_root / line).is_file():
                    files.add(line)
    return sorted(files)


def should_skip_ha_live(paths: list[str], patterns: list[str] | None = None) -> bool:
    """Return True when all changed paths match docs/tests/translations/lockfiles."""
    if not paths:
        return False
    pats = patterns or DEFAULT_SKIP_HA_LIVE_PATHS
    for path in paths:
        matched = False
        for pat in pats:
            if fnmatch.fnmatch(path, pat) or (
                pat.endswith("/**") and path.startswith(pat[:-2])
            ):
                matched = True
                break
        if not matched:
            return False
    return True


def _run_check(name: str, cmd: list[str], cwd: Path) -> CheckResult:
    t0 = time.monotonic()
    res = subprocess.run(
        cmd,
        cwd=cwd,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    dt = time.monotonic() - t0
    out = ((res.stdout or "") + "\n" + (res.stderr or "")).strip()
    return CheckResult(
        name=name, ok=res.returncode == 0, duration_s=dt, output=out[:1200]
    )


def _resolve_script(repo_root: Path, name: str) -> Path | None:
    local = repo_root / "scripts" / name
    if local.is_file():
        return local
    sibling = Path(__file__).resolve().parent / name
    return sibling if sibling.is_file() else None


def _check_enabled(checks: dict[str, Any], key: str, default: bool = True) -> bool:
    val = checks.get(key, "auto")
    if isinstance(val, bool):
        return val
    return default


def build_checks(
    repo_root: Path,
    changed: list[str],
    *,
    run_all: bool,
    fix: bool,
    cfg: dict[str, Any],
) -> list[tuple[str, list[str]]]:
    checks_cfg = cfg.get("checks") if isinstance(cfg.get("checks"), dict) else {}
    tasks: list[tuple[str, list[str]]] = []

    py_files = [f for f in changed if f.endswith(".py")]
    kt_files = [f for f in changed if f.endswith(".kt")]
    sh_files = [f for f in changed if f.endswith(".sh")]
    md_files = [f for f in changed if f.endswith(".md")]
    yml_files = [f for f in changed if f.endswith((".yml", ".yaml"))]
    wf_files = [f for f in yml_files if f.startswith(".github/workflows/")]
    docker_files = [
        f for f in changed if Path(f).name == "Dockerfile" or Path(f).name.startswith("Dockerfile.")
    ]
    fe_files = [
        f
        for f in changed
        if f.endswith((".ts", ".tsx", ".js", ".jsx", ".mjs", ".css"))
        and any(seg in f.split("/") for seg in ("web", "frontend", "admin", "panel"))
    ]
    i18n_hit = run_all or any(
        "translations/" in f or f.endswith("strings.json") for f in changed
    )

    # 1. Ruff check + format
    if _check_enabled(checks_cfg, "ruff", bool(py_files or run_all)) and shutil.which(
        "ruff"
    ):
        targets = ["."] if run_all else py_files
        if targets:
            rcmd = ["ruff", "check", "--select", "E,F,W,I,UP", "--ignore", "E501,C901"]
            if fix:
                rcmd.append("--fix")
            tasks.append(("ruff-check", rcmd + targets))
            fcmd = ["ruff", "format"] + ([] if fix else ["--check"]) + targets
            tasks.append(("ruff-format", fcmd))

    # 2. Markdownlint
    if (
        _check_enabled(checks_cfg, "markdownlint", bool(md_files or run_all))
        and (md_files or run_all)
        and (shutil.which("markdownlint-cli2") or shutil.which("npx"))
    ):
        md_bin = (
            ["markdownlint-cli2"]
            if shutil.which("markdownlint-cli2")
            else ["npx", "--no-install", "markdownlint-cli2"]
        )
        if fix:
            md_bin.append("--fix")
        md_targets = ["**/*.md"] if run_all else md_files
        tasks.append(("markdownlint", md_bin + md_targets))

    # 2b. Documentation & README quality gate
    dq_script = _resolve_script(repo_root, "check_docs_quality.py")
    if (
        _check_enabled(checks_cfg, "docs_quality", bool(md_files or run_all))
        and (md_files or run_all)
        and dq_script
    ):
        dq_cmd = [sys.executable, str(dq_script), "--repo-root", str(repo_root)]
        if not run_all:
            dq_cmd.extend(md_files)
        tasks.append(("docs-quality", dq_cmd))

    # 3. File line limit guard (<= 500 lines)
    limit_script = _resolve_script(repo_root, "check_file_line_limit.py")
    if _check_enabled(checks_cfg, "line_limit", True) and limit_script:
        tasks.append(
            (
                "line-limit",
                [sys.executable, str(limit_script), "--repo-root", str(repo_root)],
            )
        )

    # 4. Private data guard
    priv_script = _resolve_script(repo_root, "check_private_data.py")
    if _check_enabled(checks_cfg, "private_data", True) and priv_script:
        tasks.append(("private-data", [sys.executable, str(priv_script)]))

    # 4b. Python hygiene guard (no raise e, except: pass, NotImplementedError)
    hygiene_script = _resolve_script(repo_root, "check_python_hygiene.py")
    if (
        _check_enabled(checks_cfg, "python_hygiene", bool(py_files or run_all))
        and (py_files or run_all)
        and hygiene_script
    ):
        h_args = [sys.executable, str(hygiene_script), "--repo-root", str(repo_root)]
        if not run_all:
            h_args.extend(py_files)
        tasks.append(("python-hygiene", h_args))

    # 5. i18n parity
    i18n_script = _resolve_script(repo_root, "check_i18n.py")
    if _check_enabled(checks_cfg, "i18n", i18n_hit) and i18n_hit and i18n_script:
        tasks.append(
            ("i18n", [sys.executable, str(i18n_script), "--repo-root", str(repo_root)])
        )

    # 6. UX compliance
    ux_script = _resolve_script(repo_root, "test_ux_compliance.mjs")
    if (
        _check_enabled(checks_cfg, "ux_compliance", bool(fe_files))
        and fe_files
        and ux_script
        and shutil.which("node")
    ):
        tasks.append(
            (
                "ux-compliance",
                ["node", str(ux_script), "--dir", str(repo_root), "--strict"],
            )
        )

    # 7. yamllint
    if (
        _check_enabled(checks_cfg, "yamllint", bool(yml_files))
        and yml_files
        and shutil.which("yamllint")
    ):
        tasks.append(
            (
                "yamllint",
                [
                    "yamllint",
                    "-d",
                    "{extends: default, rules: {line-length: disable, truthy: disable, document-start: disable, comments: disable}}",
                ]
                + yml_files,
            )
        )

    # 8. mypy on changed python files (when configured)
    has_mypy_cfg = (repo_root / "pyproject.toml").is_file() or (
        repo_root / "mypy.ini"
    ).is_file()
    if (
        _check_enabled(checks_cfg, "mypy", False)
        and has_mypy_cfg
        and py_files
        and not run_all
        and shutil.which("mypy")
    ):
        tasks.append(("mypy", ["mypy", "--ignore-missing-imports"] + py_files))

    # 9. UTF-8 encoding guard
    enc_script = _resolve_script(repo_root, "check_encoding.py")
    if _check_enabled(checks_cfg, "encoding", True) and enc_script and (changed or run_all):
        tasks.append(("encoding", [sys.executable, str(enc_script), "--self-test"]))

    # 10. Kotlin safety & KDoc nested block-comment guard
    kt_script = _resolve_script(repo_root, "check_kotlin_safety.py")
    if _check_enabled(checks_cfg, "kotlin_safety", bool(kt_files)) and kt_files and kt_script:
        tasks.append(("kotlin-safety", [sys.executable, str(kt_script)] + kt_files))

    # 11. Compose UI & design hygiene guard
    compose_script = _resolve_script(repo_root, "check_compose_ui_hygiene.py")
    if _check_enabled(checks_cfg, "compose_hygiene", bool(kt_files)) and kt_files and compose_script:
        tasks.append(("compose-hygiene", [sys.executable, str(compose_script)] + kt_files))

    # 12. Dockerfile hygiene guard
    df_script = _resolve_script(repo_root, "check_dockerfile_hygiene.py")
    if (
        _check_enabled(checks_cfg, "dockerfile_hygiene", bool(docker_files or run_all))
        and (docker_files or run_all)
        and df_script
    ):
        df_cmd = [sys.executable, str(df_script), "--repo-root", str(repo_root)]
        if not run_all:
            df_cmd.extend(docker_files)
        tasks.append(("dockerfile", df_cmd))

    # 13. Actionlint on changed workflow files (when binary available)
    al_bin = shutil.which("actionlint")
    if not al_bin:
        cached_al = Path.home() / ".cache" / "actionlint" / "actionlint"
        if cached_al.is_file():
            al_bin = str(cached_al)
    if _check_enabled(checks_cfg, "actionlint", bool(wf_files)) and wf_files and al_bin:
        tasks.append(("actionlint", [al_bin, "-pyflakes=", "-ignore", "create-github-app-token"] + wf_files))

    # 14. ShellCheck on changed shell scripts (when installed)
    if _check_enabled(checks_cfg, "shellcheck", bool(sh_files)) and sh_files and shutil.which("shellcheck"):
        tasks.append(("shellcheck", ["shellcheck", "--severity=warning", "--shell=bash"] + sh_files))

    # 15. Repo-local invariant / privacy / plugin schema gates
    if _check_enabled(checks_cfg, "ci_invariants", True):
        for label, sname in (
            ("ci-invariants", "check-ci-invariants.py"),
            ("repo-privacy", "check-privacy.py"),
            ("plugin-schema", "validate-plugins.py"),
        ):
            local_s = repo_root / "scripts" / sname
            if local_s.is_file():
                tasks.append((label, [sys.executable, str(local_s)]))

    return tasks


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Fast parallel local pre-push gate.")
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--base", default=None, help="Base git ref for changed files.")
    parser.add_argument("--staged", action="store_true", help="Inspect only staged index files.")
    parser.add_argument("--all", action="store_true", help="Check entire repository.")
    parser.add_argument(
        "--fix", action="store_true", help="Auto-fix safe lint/format issues."
    )
    parser.add_argument(
        "--dry-run", action="store_true", help="Print planned checks only."
    )
    parser.add_argument(
        "--check-skip-ha-live",
        action="store_true",
        help="Exit 0 if HA Dev Live can be skipped for current diff, else exit 1.",
    )
    args = parser.parse_args(argv)

    root = Path(args.repo_root).resolve()
    cfg = load_preflight_config(root)
    if cfg.get("enabled") is False:
        print("preflight_gate: disabled via repo config.")
        return 0

    changed = [] if args.all else get_changed_files(root, args.base, staged_only=args.staged)
    if args.check_skip_ha_live:
        pats = cfg.get("skip_ha_live_paths")
        skip = should_skip_ha_live(changed, pats if isinstance(pats, list) else None)
        print("skip_ha_live=true" if skip else "skip_ha_live=false")
        return 0 if skip else 1

    tasks = build_checks(root, changed, run_all=args.all, fix=args.fix, cfg=cfg)
    if args.dry_run:
        for name, cmd in tasks:
            print(f"[DRY-RUN] {name}: {' '.join(cmd)}")
        return 0
    if not tasks:
        print("PASS: no applicable checks for changed files.")
        return 0

    t_start = time.monotonic()
    results: list[CheckResult] = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=min(len(tasks), 6)) as pool:
        futs = {pool.submit(_run_check, name, cmd, root): name for name, cmd in tasks}
        for fut in concurrent.futures.as_completed(futs):
            results.append(fut.result())
    results.sort(key=lambda r: r.name)
    total_s = time.monotonic() - t_start

    failed = 0
    print(f"Preflight Gate ({len(results)} checks, {total_s:.2f}s):")
    for r in results:
        tag = "PASS" if r.ok else "FAIL"
        print(f"  [{tag}] {r.name:<15} {r.duration_s:.2f}s")
        if not r.ok:
            failed += 1
            if r.output:
                print("    " + r.output.replace("\n", "\n    "))
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())

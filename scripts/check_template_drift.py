#!/usr/bin/env python3
"""Detect policy drift and optionally auto-revert direct edits to repo-template managed files."""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any

import yaml

try:
    from scripts.fleet_sync.constants import (
        RENOVATE_PRESET,
        TEMPLATE_MAJOR,
        TOOLCHAIN_PROVIDED_NPM_DEPS,
        TOOLCHAIN_PROVIDED_PY_TEST_DEPS,
    )
except ImportError:
    from fleet_sync.constants import (  # type: ignore[import-not-found,no-redef]
        RENOVATE_PRESET,
        TEMPLATE_MAJOR,
        TOOLCHAIN_PROVIDED_NPM_DEPS,
        TOOLCHAIN_PROVIDED_PY_TEST_DEPS,
    )

__version__ = "12.6.10"

DOCS_URL = "https://faserf.github.io/repo-template/template_drift/"
BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"

EXEMPT_ACTORS = {"faserf-hermes-agent[bot]", "renovate[bot]", "dependabot[bot]"}
EXEMPT_BRANCH_PREFIXES = (
    "renovate/",
    "chore/standardize-hermes-template",
    "dependabot/",
)

_IGNORED_DIRS = frozenset(
    {".git", "node_modules", "dist", "build", ".venv", ".venv314", "__pycache__"}
)
_DEP_SECTIONS = (
    "dependencies",
    "devDependencies",
    "peerDependencies",
    "optionalDependencies",
)
_MAJOR_NUM_RE = re.compile(r"(\d+)")
_WHEEL_VER_RE = re.compile(
    r"faserf-(?:ha-templates|addon-sdk)(?:\[[^\]]+\])?\s*@\s*https://github\.com/FaserF/repo-template/releases/download/v(\d+)"
)
_REQ_NAME_RE = re.compile(r"^\s*([A-Za-z0-9][A-Za-z0-9._-]*)")
_CALLER_RE = re.compile(
    r"^FaserF/repo-template/\.github/workflows/reusable-[^@\s]+@v(\d+)(?:\.\d+)*$"
)


@dataclass(frozen=True)
class DriftFinding:
    """Single policy drift violation reported by ``check_policy_drift``."""

    check: str
    path: str
    message: str


def is_exempt_context(repo_full_name: str, actor: str, branch: str) -> bool:
    """Return True if drift guard should be skipped for this repository/actor/branch."""
    if repo_full_name == "FaserF/repo-template":
        return True
    if actor in EXEMPT_ACTORS:
        return True
    return any(branch.startswith(p) for p in EXEMPT_BRANCH_PREFIXES)


def _load_repo_cfg(repo_root: Path) -> dict[str, Any]:
    try:
        from scripts.repo_config import load_repo_config
    except ImportError:
        from repo_config import load_repo_config  # type: ignore[import-not-found,no-redef]

    return load_repo_config(repo_root)


def _extract_major(spec: str) -> int | None:
    m = _MAJOR_NUM_RE.search(spec.strip())
    return int(m.group(1)) if m else None


def _check_renovate_preset(
    repo_root: Path, repo_cfg: dict[str, Any]
) -> list[DriftFinding]:
    findings: list[DriftFinding] = []
    if repo_cfg.get("deprecated"):
        return findings
    ren_cfg = repo_cfg.get("renovate")
    if isinstance(ren_cfg, dict) and ren_cfg.get("enabled") is False:
        return findings

    if (repo_root / "renovate.json").is_file():
        findings.append(
            DriftFinding(
                check="renovate-preset",
                path="renovate.json",
                message="Root renovate.json is retired; move to .github/renovate.json extending the shared preset.",
            )
        )

    gh_ren = repo_root / ".github" / "renovate.json"
    if not gh_ren.is_file():
        findings.append(
            DriftFinding(
                check="renovate-preset",
                path=".github/renovate.json",
                message=f"Missing .github/renovate.json extending {RENOVATE_PRESET}.",
            )
        )
        return findings

    try:
        cfg = json.loads(gh_ren.read_text(encoding="utf-8"))
    except (OSError, json.JSONDecodeError) as exc:
        findings.append(
            DriftFinding(
                check="renovate-preset",
                path=".github/renovate.json",
                message=f"Invalid JSON in .github/renovate.json: {exc}",
            )
        )
        return findings

    extends = cfg.get("extends") if isinstance(cfg, dict) else None
    if not isinstance(extends, list) or RENOVATE_PRESET not in extends:
        findings.append(
            DriftFinding(
                check="renovate-preset",
                path=".github/renovate.json",
                message=f".github/renovate.json must extend '{RENOVATE_PRESET}'.",
            )
        )
    return findings


def _check_no_duplicate_toolchain_deps(repo_root: Path) -> list[DriftFinding]:
    findings: list[DriftFinding] = []
    fe_pkg = repo_root / "frontend" / "package.json"
    if fe_pkg.is_file():
        try:
            data = json.loads(fe_pkg.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            data = None
        if isinstance(data, dict):
            dupes: list[str] = []
            for section in ("dependencies", "devDependencies"):
                deps = data.get(section)
                if isinstance(deps, dict):
                    dupes.extend(
                        dep for dep in deps if dep in TOOLCHAIN_PROVIDED_NPM_DEPS
                    )
            if dupes:
                findings.append(
                    DriftFinding(
                        check="no-duplicate-toolchain-deps",
                        path="frontend/package.json",
                        message=(
                            "Duplicate @faserf/toolchain dependencies found: "
                            + ", ".join(sorted(set(dupes)))
                        ),
                    )
                )

    req_test = repo_root / "requirements_test.txt"
    if req_test.is_file():
        py_dupes: list[str] = []
        for raw_line in req_test.read_text(
            encoding="utf-8", errors="ignore"
        ).splitlines():
            stripped = raw_line.strip()
            if not stripped or stripped.startswith("#"):
                continue
            m = _REQ_NAME_RE.match(stripped)
            if not m:
                continue
            norm = m.group(1).lower().replace("_", "-")
            if norm in TOOLCHAIN_PROVIDED_PY_TEST_DEPS:
                py_dupes.append(norm)
        if py_dupes:
            findings.append(
                DriftFinding(
                    check="no-duplicate-toolchain-deps",
                    path="requirements_test.txt",
                    message=(
                        "Duplicate faserf-ha-templates[test] dependencies found: "
                        + ", ".join(sorted(set(py_dupes)))
                    ),
                )
            )
    return findings


def _check_faserf_version_floor(repo_root: Path) -> list[DriftFinding]:
    findings: list[DriftFinding] = []
    for pkg in sorted(repo_root.rglob("package.json")):
        if any(part in _IGNORED_DIRS for part in pkg.relative_to(repo_root).parts):
            continue
        try:
            data = json.loads(pkg.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            continue
        if not isinstance(data, dict):
            continue
        rel = pkg.relative_to(repo_root).as_posix()
        for section in _DEP_SECTIONS:
            deps = data.get(section)
            if not isinstance(deps, dict):
                continue
            for name, spec in deps.items():
                if not name.startswith("@faserf/") or not isinstance(spec, str):
                    continue
                major = _extract_major(spec)
                if major is not None and major < TEMPLATE_MAJOR:
                    findings.append(
                        DriftFinding(
                            check="faserf-version-floor",
                            path=rel,
                            message=f"{name} ({spec}) is below v{TEMPLATE_MAJOR} floor.",
                        )
                    )

    for req_file in sorted(repo_root.glob("requirements*.txt")):
        txt = req_file.read_text(encoding="utf-8", errors="ignore")
        for match in _WHEEL_VER_RE.finditer(txt):
            if int(match.group(1)) < TEMPLATE_MAJOR:
                findings.append(
                    DriftFinding(
                        check="faserf-version-floor",
                        path=req_file.name,
                        message=(
                            f"Wheel URL version v{match.group(1)} is below "
                            f"v{TEMPLATE_MAJOR} floor."
                        ),
                    )
                )

    sync_manifest = repo_root / ".github" / "template-sync.json"
    if sync_manifest.is_file():
        try:
            mdata = json.loads(sync_manifest.read_text(encoding="utf-8"))
        except (OSError, json.JSONDecodeError):
            mdata = None
        if isinstance(mdata, dict):
            tref = str(mdata.get("template_ref") or "")
            major = _extract_major(tref)
            if major is not None and major < TEMPLATE_MAJOR:
                findings.append(
                    DriftFinding(
                        check="faserf-version-floor",
                        path=".github/template-sync.json",
                        message=f"template_ref '{tref}' is below v{TEMPLATE_MAJOR} floor.",
                    )
                )
    return findings


def _check_caller_only_workflows(
    repo_root: Path, repo_cfg: dict[str, Any]
) -> list[DriftFinding]:
    findings: list[DriftFinding] = []
    wf_dir = repo_root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return findings

    raw_keep = repo_cfg.get("keep_local_workflows")
    keep_local = (
        {str(item).strip() for item in raw_keep if str(item).strip()}
        if isinstance(raw_keep, list)
        else set()
    )

    for wf in sorted(wf_dir.glob("*.y*ml")):
        if wf.name in keep_local:
            continue
        rel = wf.relative_to(repo_root).as_posix()
        try:
            data = yaml.safe_load(wf.read_text(encoding="utf-8"))
        except yaml.YAMLError as exc:
            findings.append(
                DriftFinding(
                    check="caller-only-workflows",
                    path=rel,
                    message=f"Invalid YAML in workflow: {exc}",
                )
            )
            continue
        if not isinstance(data, dict):
            continue
        jobs = data.get("jobs")
        if not isinstance(jobs, dict) or not jobs:
            findings.append(
                DriftFinding(
                    check="caller-only-workflows",
                    path=rel,
                    message="Workflow defines no jobs.",
                )
            )
            continue
        for job_name, job_data in jobs.items():
            if not isinstance(job_data, dict):
                continue
            uses = str(job_data.get("uses") or "").strip()
            has_steps = bool(job_data.get("steps"))
            m = _CALLER_RE.match(uses)
            if has_steps or not m or int(m.group(1)) < TEMPLATE_MAJOR:
                findings.append(
                    DriftFinding(
                        check="caller-only-workflows",
                        path=rel,
                        message=(
                            f"Job '{job_name}' must be a thin caller to "
                            f"FaserF/repo-template/.github/workflows/reusable-*.yml@v{TEMPLATE_MAJOR}+ "
                            "(or list workflow in keep_local_workflows)."
                        ),
                    )
                )
    return findings


def check_policy_drift(repo_root: Path) -> list[DriftFinding]:
    """Run all v6 policy checks on *repo_root* and return detected findings."""
    repo_cfg = _load_repo_cfg(repo_root)
    findings: list[DriftFinding] = []
    findings.extend(_check_renovate_preset(repo_root, repo_cfg))
    findings.extend(_check_no_duplicate_toolchain_deps(repo_root))
    findings.extend(_check_faserf_version_floor(repo_root))
    findings.extend(_check_caller_only_workflows(repo_root, repo_cfg))
    return findings


def check_and_revert_drift(
    *,
    repo_root: Path,
    template_root: Path,
    repo_full_name: str,
    auto_revert: bool = False,
) -> tuple[bool, list[str]]:
    """Run local template sync against template_root; return (had_drift, changed_files).

    When ``auto_revert`` is False (--check mode), sync executes against an isolated
    temporary copy so ``repo_root`` is never mutated.
    """
    import shutil
    import tempfile

    sync_script = template_root / "scripts" / "fleet_template_sync.py"
    if not sync_script.is_file():
        return False, []

    if auto_revert:
        target_root = repo_root
        tmpdir_ctx = None
    else:
        tmpdir_ctx = tempfile.TemporaryDirectory(prefix="faserf-drift-check-")
        target_root = Path(tmpdir_ctx.name) / repo_root.name
        shutil.copytree(
            repo_root,
            target_root,
            symlinks=True,
            ignore=shutil.ignore_patterns("node_modules", "build", "dist", ".venv", ".venv314", "__pycache__", ".gradle"),
        )

    try:
        cmd = [
            sys.executable,
            str(sync_script),
            "--local",
            "--repo-path",
            str(target_root),
            "--repos",
            repo_full_name,
            "--apply",
        ]
        res = subprocess.run(
            cmd, cwd=template_root, capture_output=True, text=True, check=False
        )
        if res.returncode != 0:
            print(f"Template drift check failed to run sync: {res.stderr}", file=sys.stderr)
            return False, []

        status = subprocess.run(
            ["git", "-C", str(target_root), "status", "--porcelain"],
            capture_output=True,
            text=True,
            check=False,
        )
        changed = [line[3:].strip() for line in status.stdout.splitlines() if line.strip()]
        if not changed:
            return False, []

        if auto_revert:
            subprocess.run(
                ["git", "-C", str(repo_root), "config", "user.name", BOT_NAME], check=False
            )
            subprocess.run(
                ["git", "-C", str(repo_root), "config", "user.email", BOT_EMAIL],
                check=False,
            )
            subprocess.run(["git", "-C", str(repo_root), "add", "-A"], check=False)
            msg = (
                "chore(template): revert direct edit to template-managed files\n\n"
                "Direct edits to files or README sections managed by FaserF/repo-template were reverted automatically.\n"
                f"Learn how to customize safely via .github/repo-config.yml or <!-- readme:custom-start -->:\n{DOCS_URL}\n"
            )
            subprocess.run(["git", "-C", str(repo_root), "commit", "-m", msg], check=False)
            subprocess.run(["git", "-C", str(repo_root), "push"], check=False)
        return True, changed
    finally:
        if tmpdir_ctx is not None:
            tmpdir_ctx.cleanup()


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path("."))
    parser.add_argument("--template-root", type=Path, required=False)
    parser.add_argument("--repo-name", default=os.environ.get("GITHUB_REPOSITORY", ""))
    parser.add_argument("--auto-revert", action="store_true")
    parser.add_argument(
        "--check",
        action="store_true",
        help="Check mode (default; report drift without auto-reverting)",
    )
    parser.add_argument(
        "--policy-only",
        action="store_true",
        help="Only run v6 policy checks (skip local template sync diff)",
    )
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    repo_name = args.repo_name or f"FaserF/{repo_root.name}"
    actor = os.environ.get("GITHUB_ACTOR", "")
    branch = os.environ.get("GITHUB_HEAD_REF") or os.environ.get("GITHUB_REF_NAME", "")

    if is_exempt_context(repo_name, actor, branch):
        print(
            f"Template drift guard skipped (repo={repo_name}, actor={actor}, branch={branch})."
        )
        return 0

    exit_code = 0
    if not args.policy_only and args.template_root is not None:
        had_drift, changed = check_and_revert_drift(
            repo_root=repo_root,
            template_root=args.template_root.resolve(),
            repo_full_name=repo_name,
            auto_revert=args.auto_revert,
        )
        if had_drift:
            files_str = ", ".join(changed[:10])
            if args.auto_revert:
                print(
                    f"::warning::Reverted direct edits to template-managed files ({files_str}). "
                    f"See {DOCS_URL}"
                )
            else:
                print(
                    f"::error::Unauthorized edit to template-managed files ({files_str}). "
                    f"See {DOCS_URL}",
                    file=sys.stderr,
                )
                exit_code = 1

    policy_findings = check_policy_drift(repo_root)
    if policy_findings:
        for f in policy_findings:
            print(
                f"::error file={f.path}::[{f.check}] {f.message}",
                file=sys.stderr,
            )
        exit_code = 1

    if exit_code == 0:
        print("No unauthorized template or policy drift detected.")
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Detect and optionally auto-revert unauthorized direct edits to repo-template managed files."""

from __future__ import annotations

import argparse
import os
import subprocess
import sys
from pathlib import Path

__version__ = "1.5.0"

DOCS_URL = "https://faserf.github.io/repo-template/TEMPLATE_DRIFT.html"
BOT_NAME = "faserf-hermes-agent[bot]"
BOT_EMAIL = "342667397+faserf-hermes-agent[bot]@users.noreply.github.com"

EXEMPT_ACTORS = {"faserf-hermes-agent[bot]", "renovate[bot]", "dependabot[bot]"}
EXEMPT_BRANCH_PREFIXES = ("renovate/", "chore/standardize-hermes-template", "dependabot/")


def is_exempt_context(repo_full_name: str, actor: str, branch: str) -> bool:
    """Return True if drift guard should be skipped for this repository/actor/branch."""
    if repo_full_name == "FaserF/repo-template":
        return True
    if actor in EXEMPT_ACTORS:
        return True
    return any(branch.startswith(p) for p in EXEMPT_BRANCH_PREFIXES)


def check_and_revert_drift(
    *,
    repo_root: Path,
    template_root: Path,
    repo_full_name: str,
    auto_revert: bool = False,
) -> tuple[bool, list[str]]:
    """Run local template sync against template_root; return (had_drift, changed_files)."""
    sync_script = template_root / "scripts" / "fleet_template_sync.py"
    if not sync_script.is_file():
        return False, []

    cmd = [
        sys.executable,
        str(sync_script),
        "--local",
        "--repo-path",
        str(repo_root),
        "--repos",
        repo_full_name,
        "--apply",
    ]
    res = subprocess.run(cmd, cwd=template_root, capture_output=True, text=True, check=False)
    if res.returncode != 0:
        print(f"Template drift check failed to run sync: {res.stderr}", file=sys.stderr)
        return False, []

    status = subprocess.run(
        ["git", "-C", str(repo_root), "status", "--porcelain"],
        capture_output=True,
        text=True,
        check=False,
    )
    changed = [
        line[3:].strip()
        for line in status.stdout.splitlines()
        if line.strip()
    ]
    if not changed:
        return False, []

    if auto_revert:
        subprocess.run(["git", "-C", str(repo_root), "config", "user.name", BOT_NAME], check=False)
        subprocess.run(["git", "-C", str(repo_root), "config", "user.email", BOT_EMAIL], check=False)
        subprocess.run(["git", "-C", str(repo_root), "add", "-A"], check=False)
        msg = (
            "chore(template): revert direct edit to template-managed files\n\n"
            "Direct edits to files or README sections managed by FaserF/repo-template were reverted automatically.\n"
            f"Learn how to customize safely via .github/hermes-repo.yml or <!-- readme:custom-start -->:\n{DOCS_URL}\n"
        )
        subprocess.run(["git", "-C", str(repo_root), "commit", "-m", msg], check=False)
        subprocess.run(["git", "-C", str(repo_root), "push"], check=False)
    return True, changed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", type=Path, default=Path("."))
    parser.add_argument("--template-root", type=Path, required=True)
    parser.add_argument("--repo-name", default=os.environ.get("GITHUB_REPOSITORY", ""))
    parser.add_argument("--auto-revert", action="store_true")
    args = parser.parse_args(argv)

    repo_root = args.repo_root.resolve()
    repo_name = args.repo_name or f"FaserF/{repo_root.name}"
    actor = os.environ.get("GITHUB_ACTOR", "")
    branch = os.environ.get("GITHUB_HEAD_REF") or os.environ.get("GITHUB_REF_NAME", "")

    if is_exempt_context(repo_name, actor, branch):
        print(f"Template drift guard skipped (repo={repo_name}, actor={actor}, branch={branch}).")
        return 0

    had_drift, changed = check_and_revert_drift(
        repo_root=repo_root,
        template_root=args.template_root.resolve(),
        repo_full_name=repo_name,
        auto_revert=args.auto_revert,
    )
    if not had_drift:
        print("No unauthorized template drift detected.")
        return 0

    files_str = ", ".join(changed[:10])
    if args.auto_revert:
        print(
            f"::warning::Reverted direct edits to template-managed files ({files_str}). "
            f"See {DOCS_URL}"
        )
        return 0

    print(
        f"::error::Unauthorized edit to template-managed files ({files_str}). "
        f"See {DOCS_URL}",
        file=sys.stderr,
    )
    return 1


if __name__ == "__main__":
    raise SystemExit(main())

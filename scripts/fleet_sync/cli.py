"""CLI entry point for ``scripts/fleet_template_sync.py``."""

from __future__ import annotations

import argparse
import logging
import shutil
import tempfile
from pathlib import Path

from .constants import FLEET_MANIFEST, PILOT_REPOS
from .github_ops import sync_repository
from .manifest import resolve_all_targets
from .repo_files import run_cmd
from .summary import build_dynamic_pr_summary
from .sync_apply import apply_sync_to_clone

log = logging.getLogger("fleet_template_sync")


def main(sync_tool_version: str = "5.0.0") -> None:
    parser = argparse.ArgumentParser(description="Fleet Template Synchronizer")
    parser.add_argument(
        "--version", action="version", version=f"%(prog)s {sync_tool_version}"
    )
    parser.add_argument(
        "--pilot", action="store_true", help="Run only on the 4 pilot repositories"
    )
    parser.add_argument(
        "--all",
        action="store_true",
        help="Run across all repositories declared in fleet.yml (auditing via gh)",
    )
    parser.add_argument(
        "--manifest",
        type=Path,
        default=FLEET_MANIFEST,
        help="Path to fleet.yml manifest (default: repo root fleet.yml)",
    )
    parser.add_argument(
        "--repos",
        nargs="+",
        help="Specific repositories to sync (e.g. FaserF/ShieldDNS)",
    )
    parser.add_argument(
        "--apply",
        action="store_true",
        help="Apply changes and open PRs (default is dry-run)",
    )
    parser.add_argument(
        "--local",
        action="store_true",
        help="Sync a local checked-out repository path in-place without cloning or opening PRs",
    )
    parser.add_argument(
        "--repo-path",
        default=".",
        help="Local repository path when --local is set (default: .)",
    )
    args = parser.parse_args()

    if args.local:
        repo_path = Path(args.repo_path).resolve()
        repo_name = args.repos[0] if args.repos else f"FaserF/{repo_path.name}"
        if not args.apply:
            with tempfile.TemporaryDirectory() as tmpdir:
                tmp_repo = Path(tmpdir) / repo_path.name
                shutil.copytree(
                    repo_path,
                    tmp_repo,
                    ignore=shutil.ignore_patterns(
                        ".git", "node_modules", ".venv", ".venv314"
                    ),
                )
                changes = apply_sync_to_clone(
                    tmp_repo, repo_name, sync_tool_version=sync_tool_version
                )
                title, _ = build_dynamic_pr_summary(changes)
                log.info(
                    "[LOCAL DRY-RUN] %s -> %s (changes=%s)",
                    repo_name,
                    title,
                    changes.has_changes(),
                )
        else:
            changes = apply_sync_to_clone(
                repo_path, repo_name, sync_tool_version=sync_tool_version
            )
            title, _ = build_dynamic_pr_summary(changes)
            log.info(
                "[LOCAL APPLY] %s -> %s (changes=%s)",
                repo_name,
                title,
                changes.has_changes(),
            )
        return

    targets: list[str]
    if args.pilot:
        targets = PILOT_REPOS
    elif args.repos:
        targets = [r for item in args.repos for r in item.split() if r.strip()]
    elif args.all:
        targets, missing = resolve_all_targets(
            manifest_path=args.manifest, gh_runner=run_cmd
        )
        if missing:
            log.warning(
                "%d repo(s) found via gh are missing from %s: %s",
                len(missing),
                args.manifest,
                ", ".join(missing),
            )
    else:
        log.info(
            "No targets specified. Use --pilot, --repos, or --all. (Defaulting to --pilot)"
        )
        targets = PILOT_REPOS

    log.info("Selected %d target repositories for synchronization.", len(targets))
    successes = sum(
        1
        for t in targets
        if sync_repository(t, apply=args.apply, sync_tool_version=sync_tool_version)
    )
    log.info(
        "Completed template sync: %d/%d repositories processed successfully.",
        successes,
        len(targets),
    )

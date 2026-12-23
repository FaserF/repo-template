"""CLI entry point for ``scripts/fleet_template_sync.py``."""

from __future__ import annotations

import argparse
import logging
import shutil
import tempfile
from pathlib import Path

from .constants import FLEET_MANIFEST, PILOT_REPOS
from .github_ops import sync_repository
from .manifest import (
    auto_register_missing_ha_repos,
    ignored_repo_names,
    resolve_all_targets,
)
from .models import SyncChangeSet
from .repo_files import run_cmd
from .summary import build_dynamic_pr_summary
from .sync_apply import apply_sync_to_clone

log = logging.getLogger("fleet_template_sync")


def _log_local_changes(mode: str, repo_name: str, changes: SyncChangeSet) -> None:
    title, _ = build_dynamic_pr_summary(changes)
    log.info(
        "[%s] %s (%s) -> %s (changes=%s)",
        mode,
        repo_name,
        changes.repo_type,
        title,
        changes.has_changes(),
    )
    for section, entries in (
        ("workflows", changes.workflows),
        ("scripts", changes.scripts),
        ("configs", changes.configs),
    ):
        for entry in entries:
            suffix = f" — {entry.note}" if entry.note else ""
            ver_part = (
                f" ({entry.old_ver} -> {entry.new_ver})"
                if entry.old_ver != "—" or entry.new_ver != "—"
                else ""
            )
            print(f"  [{section}:{entry.action}] {entry.name}{ver_part}{suffix}")


def main(sync_tool_version: str = "6.0.0") -> None:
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
        "--auto-register",
        action="store_true",
        help="Detect unregistered HA integration repos via gh and add them to fleet.yml",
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
                _log_local_changes("LOCAL DRY-RUN", repo_name, changes)
        else:
            changes = apply_sync_to_clone(
                repo_path, repo_name, sync_tool_version=sync_tool_version
            )
            _log_local_changes("LOCAL APPLY", repo_name, changes)
        return

    ignored = ignored_repo_names(args.manifest)
    targets: list[str]
    if args.pilot:
        targets = PILOT_REPOS
    elif args.repos:
        raw_targets = [r for item in args.repos for r in item.split() if r.strip()]
        targets = []
        for t in raw_targets:
            full = t if "/" in t else f"FaserF/{t}"
            if full.lower() in ignored:
                log.info("Skipping ignored repository from %s: %s", args.manifest, full)
                continue
            targets.append(t)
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
            if args.auto_register:
                registered = auto_register_missing_ha_repos(
                    missing,
                    manifest_path=args.manifest,
                    gh_runner=run_cmd,
                    apply=args.apply,
                )
                if registered:
                    log.info(
                        "%s %d new HA integration repo(s) in %s: %s",
                        "Registered" if args.apply else "Would register",
                        len(registered),
                        args.manifest,
                        ", ".join(registered),
                    )
                    if args.apply:
                        targets.extend(registered)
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

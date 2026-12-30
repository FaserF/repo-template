#!/usr/bin/env python3
"""Stateless fleet AI solver scanner & dispatcher for FaserF repositories.

Replaces the legacy Oracle OpenHands scanner systemd timer:
1. Scans active fleet.yml repos for open issues labeled ``ai:ready`` (excluding bot/dashboard noise).
2. Scans latest ``CI``, ``Linter``, and ``Release`` workflow runs on default branch or open PRs.
3. Deduplicates via GitHub Actions run history (skips if ``ai-solver.yml`` is active or ran in 12h).
4. Dispatches ``ai-solver.yml`` up to ``--max-dispatch``.
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import re
import subprocess
import sys
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import yaml

__version__ = "12.6.10"

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
log = logging.getLogger("fleet_ai_scanner")

COOLDOWN = timedelta(hours=12)
WATCHED_WORKFLOWS = {"CI", "Linter", "Release"}
EXCLUDED_TITLE_RE = re.compile(r"(dependency dashboard|renovate|dependabot|^ci failure:)", re.I)
EXCLUDED_LABELS = {"wontfix", "duplicate", "invalid", "ci-failure"}
EXCLUDED_BRANCH_PREFIXES = ("ai/", "openhands/")


def gh(*args: str, timeout: int = 25) -> subprocess.CompletedProcess[str]:
    """Execute gh CLI with UTF-8 encoding."""
    return subprocess.run(
        ["gh", *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        check=False,
        env=dict(os.environ),
    )


def load_fleet_repos(manifest_path: Path, owner: str, single_repo: str = "") -> list[str]:
    """Return full owner/repo names from fleet.yml or single_repo override."""
    if single_repo:
        return [single_repo if "/" in single_repo else f"{owner}/{single_repo}"]
    if manifest_path.exists():
        data = yaml.safe_load(manifest_path.read_text(encoding="utf-8")) or {}
        excluded = {str(x) for x in (data.get("exclude") or [])}
        ignored = {str(x.get("name")) for x in (data.get("ignored") or []) if isinstance(x, dict) and x.get("name")}
        repos = [
            f"{owner}/{r['name']}"
            for r in (data.get("repos") or [])
            if isinstance(r, dict) and r.get("name") and str(r["name"]) not in excluded | ignored
        ]
        if repos:
            return repos
    res = gh("repo", "list", owner, "--limit", "200", "--no-archived", "--json", "nameWithOwner,isFork")
    if res.returncode != 0 or not res.stdout.strip():
        return []
    return [str(r["nameWithOwner"]) for r in json.loads(res.stdout) if not r.get("isFork") and r.get("nameWithOwner")]


def is_excluded_issue(issue: dict[str, Any]) -> bool:
    """Return True for Dependency Dashboards, bot authors, or excluded labels."""
    title = str(issue.get("title") or "")
    if EXCLUDED_TITLE_RE.search(title):
        return True
    labels = {str(lbl.get("name", "")).lower() for lbl in (issue.get("labels") or [])}
    if labels & EXCLUDED_LABELS:
        return True
    author = ((issue.get("author") or {}).get("login") or "").lower()
    return author.endswith("[bot]") or author in {"renovate", "dependabot"}


def has_recent_solver_run(repo_full: str, now: datetime) -> bool:
    """Return True if ai-solver.yml has an active run or completed within COOLDOWN."""
    res = gh(
        "run",
        "list",
        "-R",
        repo_full,
        "--workflow",
        "ai-solver.yml",
        "--limit",
        "5",
        "--json",
        "status,createdAt,displayTitle",
    )
    if res.returncode != 0 or not res.stdout.strip():
        return False
    try:
        runs = json.loads(res.stdout) or []
    except json.JSONDecodeError:
        return False
    for run in runs:
        status = str(run.get("status") or "").lower()
        if status in {"queued", "in_progress", "waiting"}:
            return True
        ts = str(run.get("createdAt") or "")
        try:
            created = datetime.fromisoformat(ts.replace("Z", "+00:00"))
        except ValueError:
            continue
        if (now - created) < COOLDOWN:
            return True
    return False


def find_ready_issues(owner: str, allowed_repos: set[str]) -> list[dict[str, Any]]:
    """Find open issues labeled ai:ready across allowed repositories."""
    items: list[dict[str, Any]] = []
    res = gh(
        "search",
        "issues",
        "--owner",
        owner,
        "--state",
        "open",
        "--label",
        "ai:ready",
        "--limit",
        "50",
        "--json",
        "repository,number,title,labels,author,url",
    )
    if res.returncode != 0 or not res.stdout.strip():
        return items
    try:
        issues = json.loads(res.stdout) or []
    except json.JSONDecodeError:
        return items
    for issue in issues:
        if is_excluded_issue(issue):
            continue
        repo_full = str((issue.get("repository") or {}).get("nameWithOwner") or "")
        num = int(issue.get("number") or 0)
        if not repo_full or not num or (allowed_repos and repo_full not in allowed_repos):
            continue
        items.append(
            {
                "repo": repo_full,
                "kind": "issue",
                "target_number": str(num),
                "reason": f"ai:ready issue #{num}: {issue.get('title', '')}",
            }
        )
    return items


def find_failed_ci_run(repo_full: str) -> dict[str, Any] | None:
    """Return latest failed watched workflow run on a non-AI branch for repo_full."""
    res = gh(
        "run",
        "list",
        "-R",
        repo_full,
        "--limit",
        "5",
        "--json",
        "databaseId,name,conclusion,headBranch,event,url",
    )
    if res.returncode != 0 or not res.stdout.strip():
        return None
    try:
        runs = json.loads(res.stdout) or []
    except json.JSONDecodeError:
        return None
    for run in runs:
        name = str(run.get("name") or "")
        branch = str(run.get("headBranch") or "")
        conclusion = str(run.get("conclusion") or "").lower()
        event = str(run.get("event") or "").lower()
        if conclusion not in {"failure", "timed_out"}:
            continue
        if name not in WATCHED_WORKFLOWS:
            continue
        if branch.startswith(EXCLUDED_BRANCH_PREFIXES):
            continue
        if event not in {"push", "pull_request", "workflow_dispatch"}:
            continue
        return {
            "repo": repo_full,
            "kind": "ci_failure",
            "target_number": "",
            "reason": f"failed {name} run {run.get('databaseId')} on {branch}",
        }
    return None


def dispatch_solver(item: dict[str, Any], *, dry_run: bool) -> bool:
    """Dispatch ai-solver.yml for an actionable item."""
    repo_full = str(item["repo"])
    target_number = str(item.get("target_number") or "")
    if dry_run:
        log.info("[dry-run] Would dispatch ai-solver.yml for %s (%s)", repo_full, item["reason"])
        return True
    args = ["workflow", "run", "ai-solver.yml", "-R", repo_full]
    if target_number:
        args += ["-f", f"target_number={target_number}"]
    res = gh(*args)
    if res.returncode == 0:
        log.info("Dispatched ai-solver.yml for %s (%s)", repo_full, item["reason"])
        return True
    log.warning("Failed dispatching ai-solver.yml on %s: %s", repo_full, res.stderr.strip()[:160])
    return False


def scan_and_dispatch(
    manifest_path: Path,
    owner: str,
    *,
    single_repo: str = "",
    max_dispatch: int = 5,
    dry_run: bool = False,
) -> dict[str, Any]:
    """Scan fleet repos and dispatch up to max_dispatch eligible ai-solver jobs."""
    repos = load_fleet_repos(manifest_path, owner, single_repo)
    allowed = set(repos)
    now = datetime.now(UTC)

    candidates: list[dict[str, Any]] = find_ready_issues(owner, allowed)
    seen_repos = {str(c["repo"]) for c in candidates}
    for repo_full in repos:
        if repo_full in seen_repos:
            continue
        failed = find_failed_ci_run(repo_full)
        if failed:
            candidates.append(failed)

    dispatched = 0
    skipped = 0
    for item in candidates:
        if dispatched >= max(0, max_dispatch):
            break
        repo_full = str(item["repo"])
        if has_recent_solver_run(repo_full, now):
            skipped += 1
            log.info("Skipping %s (ai-solver.yml active or within 12h cooldown)", repo_full)
            continue
        if dispatch_solver(item, dry_run=dry_run):
            dispatched += 1

    summary = {
        "repos_scanned": len(repos),
        "candidates": len(candidates),
        "dispatched": dispatched,
        "skipped_cooldown": skipped,
        "dry_run": dry_run,
    }
    log.info("Scan summary: %s", json.dumps(summary, sort_keys=True))
    return summary


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Stateless fleet AI solver scanner & dispatcher.")
    parser.add_argument("--manifest", default="fleet.yml", help="Path to fleet.yml manifest")
    parser.add_argument("--owner", default=os.getenv("FLEET_SCANNER_OWNER", "FaserF"))
    parser.add_argument("--repo", default="", help="Optional single repo name or owner/repo")
    parser.add_argument("--max-dispatch", type=int, default=5, help="Max dispatches per run")
    parser.add_argument("--dry-run", action="store_true", help="Report actions without dispatching")
    args = parser.parse_args(argv)
    scan_and_dispatch(
        Path(args.manifest),
        args.owner,
        single_repo=args.repo,
        max_dispatch=args.max_dispatch,
        dry_run=args.dry_run,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

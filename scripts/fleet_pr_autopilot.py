#!/usr/bin/env python3
"""Stateless deterministic (0-token) GitHub PR autopilot for FaserF fleet repos.

Replaces the legacy Oracle systemd timer with a centralized GitHub Actions workflow:
- Deduplicates duplicate bot PRs sharing the same normalized title.
- Auto-merges green/clean bot PRs (Renovate, Dependabot, Jules, Hermes bot) with no
  unresolved review threads.
- Requests ``@renovate rebase`` on conflicting Renovate PRs (deduplicated via PR comments).
- Closes conflicting non-Renovate bot PRs and stale failing ``[Jules]`` PRs (> 7 days).
- Escalates failing bot PRs by adding ``ai:ready`` and dispatching ``ai-solver.yml``
  (deduplicated via existing label or recent workflow run within 12h).
- Never modifies human PRs (logged for visibility only).
"""

from __future__ import annotations

import argparse
import json
import logging
import os
import subprocess
import sys
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import yaml

__version__ = "12.6.10"

logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s")
log = logging.getLogger("fleet_pr_autopilot")

BOT_AUTHORS = {
    "app/renovate",
    "renovate[bot]",
    "dependabot[bot]",
    "app/dependabot",
    "app/faserf-hermes-agent",
    "faserf-hermes-agent[bot]",
    "google-labs-jules[bot]",
    "app/google-labs-jules",
}
FAIL_STATES = {"FAILURE", "ERROR", "TIMED_OUT", "CANCELLED", "STARTUP_FAILURE", "ACTION_REQUIRED"}
PENDING_STATES = {"QUEUED", "IN_PROGRESS", "PENDING", "WAITING", "REQUESTED"}
STALE_JULES_DAYS = 7
COOLDOWN = timedelta(hours=12)
REBASE_COOLDOWN = timedelta(hours=24)


def gh(*args: str, check: bool = False) -> subprocess.CompletedProcess[str]:
    """Execute gh CLI with UTF-8 encoding."""
    return subprocess.run(
        ["gh", *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=check,
        env=dict(os.environ),
    )


def load_manifest_repos(manifest_path: Path, owner: str, single_repo: str = "") -> set[str]:
    """Load allowed repo names (short names) from fleet.yml, or return single_repo."""
    if single_repo:
        return {single_repo.split("/")[-1]}
    if manifest_path.exists():
        data = yaml.safe_load(manifest_path.read_text(encoding="utf-8")) or {}
        excluded = {str(x) for x in (data.get("exclude") or [])}
        ignored = {str(x.get("name")) for x in (data.get("ignored") or []) if isinstance(x, dict) and x.get("name")}
        repos = {
            str(r.get("name"))
            for r in (data.get("repos") or [])
            if isinstance(r, dict) and r.get("name") and str(r.get("name")) not in excluded | ignored
        }
        if repos:
            return repos
    res = gh("repo", "list", owner, "--limit", "200", "--no-archived", "--json", "name,isFork")
    if res.returncode != 0 or not res.stdout.strip():
        return set()
    return {str(r["name"]) for r in json.loads(res.stdout) if not r.get("isFork") and r.get("name")}


def is_bot(pr: dict[str, Any]) -> bool:
    """Return True if PR author is a known automation bot."""
    login = ((pr.get("author") or {}).get("login") or "").lower()
    return login in BOT_AUTHORS or login.endswith("[bot]")


def check_summary(pr: dict[str, Any]) -> tuple[bool, bool]:
    """Return (any_failed, any_pending) from PR statusCheckRollup."""
    rollup = pr.get("statusCheckRollup") or []
    failed = False
    pending = False
    for ctx in rollup:
        conclusion = str(ctx.get("conclusion") or "").upper()
        state = str(ctx.get("state") or "").upper()
        status = str(ctx.get("status") or "").upper()
        if conclusion in FAIL_STATES or state in FAIL_STATES:
            failed = True
        elif status in PENDING_STATES or state in PENDING_STATES:
            pending = True
    return failed, pending


def fetch_open_prs_graphql(owner: str) -> dict[str, list[dict[str, Any]]]:
    """Fetch open PRs across all non-archived repos for owner via GraphQL."""
    query = (
        "query($q:String!,$cursor:String){search(query:$q,type:ISSUE,first:100,after:$cursor){"
        "pageInfo{hasNextPage endCursor} nodes{... on PullRequest{number title isDraft mergeable createdAt "
        "headRefName url author{login} labels(first:20){nodes{name}} repository{name isArchived} "
        "commits(last:1){nodes{commit{statusCheckRollup{contexts(first:30){nodes{"
        "... on CheckRun{name conclusion status} ... on StatusContext{context state}}}}}}}}}}"
    )
    grouped: dict[str, list[dict[str, Any]]] = {}
    cursor: str | None = None
    while True:
        args = ["api", "graphql", "-f", f"query={query}", "-f", f"q=user:{owner} is:pr is:open"]
        if cursor:
            args += ["-f", f"cursor={cursor}"]
        res = gh(*args)
        if res.returncode != 0 or not res.stdout.strip():
            log.warning("GraphQL open PR scan failed: %s", res.stderr.strip()[:200])
            break
        payload = json.loads(res.stdout).get("data", {}).get("search", {})
        for node in payload.get("nodes") or []:
            repo_info = node.get("repository") or {}
            if not repo_info or repo_info.get("isArchived"):
                continue
            rname = str(repo_info["name"])
            c_nodes = ((node.get("commits") or {}).get("nodes") or [{}])[0]
            rollup = ((c_nodes.get("commit") or {}).get("statusCheckRollup") or {}).get("contexts") or {}
            labels = [str(lbl.get("name") or "") for lbl in ((node.get("labels") or {}).get("nodes") or [])]
            grouped.setdefault(rname, []).append(
                {
                    "number": int(node["number"]),
                    "title": str(node.get("title") or ""),
                    "author": node.get("author") or {},
                    "isDraft": bool(node.get("isDraft")),
                    "mergeable": str(node.get("mergeable") or "UNKNOWN"),
                    "createdAt": str(node.get("createdAt") or ""),
                    "headRefName": str(node.get("headRefName") or ""),
                    "url": str(node.get("url") or ""),
                    "labels": labels,
                    "statusCheckRollup": rollup.get("nodes") or [],
                }
            )
        page_info = payload.get("pageInfo") or {}
        if not page_info.get("hasNextPage") or not page_info.get("endCursor"):
            break
        cursor = str(page_info["endCursor"])
    return grouped


def unresolved_review_threads(owner: str, repo: str, number: int) -> list[dict[str, Any]]:
    """Return unresolved review threads on a PR."""
    query = (
        "query($owner:String!,$name:String!,$pr:Int!){repository(owner:$owner,name:$name)"
        "{pullRequest(number:$pr){reviewThreads(first:50){nodes{isResolved path line "
        "comments(first:1){nodes{author{login} body}}}}}}}"
    )
    res = gh(
        "api",
        "graphql",
        "-f",
        f"query={query}",
        "-F",
        f"owner={owner}",
        "-F",
        f"name={repo}",
        "-F",
        f"pr={number}",
    )
    if res.returncode != 0 or not res.stdout.strip():
        return []
    try:
        data = json.loads(res.stdout)
        nodes = (
            (((data.get("data") or {}).get("repository") or {}).get("pullRequest") or {}).get("reviewThreads") or {}
        ).get("nodes") or []
    except json.JSONDecodeError:
        return []
    return [n for n in nodes if not n.get("isResolved")]


def has_recent_renovate_rebase(owner: str, repo: str, number: int, now: datetime) -> bool:
    """Return True if the latest '@renovate rebase' comment is within REBASE_COOLDOWN."""
    res = gh("pr", "view", str(number), "-R", f"{owner}/{repo}", "--json", "comments")
    if res.returncode != 0 or not res.stdout.strip():
        return False
    try:
        comments = (json.loads(res.stdout) or {}).get("comments") or []
    except json.JSONDecodeError:
        return False
    for comment in reversed(comments):
        body = str(comment.get("body") or "").strip().lower()
        if "@renovate rebase" not in body:
            continue
        ts = str(comment.get("createdAt") or "")
        try:
            dt = datetime.fromisoformat(ts.replace("Z", "+00:00"))
        except ValueError:
            return True
        return (now - dt) < REBASE_COOLDOWN
    return False


def has_recent_solver_run(owner: str, repo: str, target_number: int, now: datetime) -> bool:
    """Return True if ai-solver.yml is running or ran within COOLDOWN for this repo/target."""
    res = gh(
        "run",
        "list",
        "-R",
        f"{owner}/{repo}",
        "--workflow",
        "ai-solver.yml",
        "--limit",
        "10",
        "--json",
        "status,createdAt,displayTitle",
    )
    if res.returncode != 0 or not res.stdout.strip():
        return False
    try:
        runs = json.loads(res.stdout) or []
    except json.JSONDecodeError:
        return False
    needle = f"#{target_number}"
    for run in runs:
        status = str(run.get("status") or "").lower()
        title = str(run.get("displayTitle") or "")
        if status in {"queued", "in_progress"}:
            return True
        ts = str(run.get("createdAt") or "")
        try:
            dt = datetime.fromisoformat(ts.replace("Z", "+00:00"))
        except ValueError:
            continue
        if (now - dt) < COOLDOWN and (needle in title or str(target_number) in title):
            return True
    return False


def deduplicate_bot_prs(owner: str, repo: str, prs: list[dict[str, Any]], *, dry_run: bool) -> set[int]:
    """Close older duplicate bot PRs sharing the same normalized title."""
    by_title: dict[str, list[dict[str, Any]]] = {}
    for pr in prs:
        if not is_bot(pr):
            continue
        norm = str(pr.get("title") or "").strip().lower()
        if norm:
            by_title.setdefault(norm, []).append(pr)
    closed: set[int] = set()
    for group in by_title.values():
        if len(group) < 2:
            continue
        group.sort(key=lambda p: int(p["number"]), reverse=True)
        newest = group[0]
        for old in group[1:]:
            num = int(old["number"])
            if dry_run:
                closed.add(num)
                continue
            res = gh(
                "pr",
                "close",
                str(num),
                "-R",
                f"{owner}/{repo}",
                "--delete-branch",
                "--comment",
                f"Superseded by #{newest['number']}; closed by fleet PR autopilot.",
            )
            if res.returncode == 0:
                closed.add(num)
    return closed


def merge_pr(owner: str, repo: str, number: int) -> bool:
    """Squash-merge a PR (with regular merge fallback)."""
    for args in (
        ("pr", "merge", str(number), "-R", f"{owner}/{repo}", "--squash", "--admin", "--delete-branch"),
        ("pr", "merge", str(number), "-R", f"{owner}/{repo}", "--merge", "--admin", "--delete-branch"),
        ("pr", "merge", str(number), "-R", f"{owner}/{repo}", "--squash", "--admin"),
    ):
        if gh(*args).returncode == 0:
            return True
    return False


def escalate_pr(
    owner: str,
    repo: str,
    pr: dict[str, Any],
    budget: list[int],
    now: datetime,
    *,
    dry_run: bool,
) -> str:
    """Label failing bot PR with ai:ready and dispatch ai-solver.yml (deduplicated)."""
    number = int(pr["number"])
    labels = {str(lbl).lower() for lbl in (pr.get("labels") or [])}
    if "ai:ready" in labels or has_recent_solver_run(owner, repo, number, now):
        return "escalation skipped (cooldown/already labeled)"
    if budget[0] <= 0:
        return "escalation deferred (budget exhausted)"
    if dry_run:
        budget[0] -= 1
        return "would escalate to ai-solver"
    gh("pr", "edit", str(number), "-R", f"{owner}/{repo}", "--add-label", "ai:ready")
    res = gh("workflow", "run", "ai-solver.yml", "-R", f"{owner}/{repo}", "-f", f"target_number={number}")
    if res.returncode == 0:
        budget[0] -= 1
        return "escalated to ai-solver"
    log.warning("Failed dispatching ai-solver.yml on %s/%s#%d: %s", owner, repo, number, res.stderr.strip()[:160])
    return "escalation failed"


def process_pr(
    owner: str,
    repo: str,
    pr: dict[str, Any],
    budget: list[int],
    now: datetime,
    *,
    dry_run: bool,
) -> str:
    """Evaluate a single open PR deterministically and return outcome label."""
    number = int(pr["number"])
    author = str((pr.get("author") or {}).get("login") or "")
    if not is_bot(pr):
        return f"human PR by {author}: skipped"

    if pr.get("isDraft") and not dry_run:
        gh("pr", "ready", str(number), "-R", f"{owner}/{repo}")

    failed, pending = check_summary(pr)
    created_raw = str(pr.get("createdAt") or "")
    try:
        age = now - datetime.fromisoformat(created_raw.replace("Z", "+00:00"))
    except ValueError:
        age = timedelta(0)

    if str(pr.get("title") or "").startswith("[Jules]") and failed and age > timedelta(days=STALE_JULES_DAYS):
        if dry_run:
            return "would close stale Jules PR"
        gh(
            "pr",
            "close",
            str(number),
            "-R",
            f"{owner}/{repo}",
            "--delete-branch",
            "--comment",
            "Stale Jules PR with failing checks closed by fleet PR autopilot.",
        )
        return "closed stale Jules PR"

    if pr.get("mergeable") == "CONFLICTING":
        if "renovate" in author.lower():
            if has_recent_renovate_rebase(owner, repo, number, now):
                return "renovate rebase already requested"
            if dry_run:
                return "would request renovate rebase"
            gh("pr", "comment", str(number), "-R", f"{owner}/{repo}", "--body", "@renovate rebase")
            return "requested renovate rebase"
        if dry_run:
            return "would close conflicting bot PR"
        gh(
            "pr",
            "close",
            str(number),
            "-R",
            f"{owner}/{repo}",
            "--delete-branch",
            "--comment",
            "Conflicting bot PR closed by fleet PR autopilot; will be recreated if still relevant.",
        )
        return "closed conflicting bot PR"

    threads = unresolved_review_threads(owner, repo, number)
    if failed or threads:
        return escalate_pr(owner, repo, pr, budget, now, dry_run=dry_run)
    if pending:
        return "checks pending"
    if pr.get("mergeable") in {"MERGEABLE", "UNKNOWN"}:
        if dry_run:
            return "would merge"
        return "merged" if merge_pr(owner, repo, number) else "merge failed"
    return "merge not possible yet"


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Stateless fleet GitHub PR autopilot.")
    parser.add_argument("--manifest", default="fleet.yml", help="Path to fleet.yml manifest")
    parser.add_argument("--owner", default=os.getenv("PR_AUTOPILOT_OWNER", "FaserF"))
    parser.add_argument("--repo", default="", help="Optional single repo name or owner/repo")
    parser.add_argument("--dry-run", action="store_true", help="Report actions without mutating PRs")
    parser.add_argument("--max-escalations", type=int, default=5, help="Max ai-solver dispatches per run")
    args = parser.parse_args(argv)

    allowed = load_manifest_repos(Path(args.manifest), args.owner, args.repo)
    grouped = fetch_open_prs_graphql(args.owner)
    now = datetime.now(UTC)
    budget = [max(0, args.max_escalations)]
    counts: dict[str, int] = {}

    for repo, prs in sorted(grouped.items()):
        if allowed and repo not in allowed:
            continue
        closed_dups = deduplicate_bot_prs(args.owner, repo, prs, dry_run=args.dry_run)
        for pr in prs:
            num = int(pr["number"])
            if num in closed_dups:
                key = "would close duplicate bot PR" if args.dry_run else "closed duplicate bot PR"
                counts[key] = counts.get(key, 0) + 1
                log.info("%s/%s#%d %s -> %s", args.owner, repo, num, pr.get("title"), key)
                continue
            outcome = process_pr(args.owner, repo, pr, budget, now, dry_run=args.dry_run)
            counts[outcome] = counts.get(outcome, 0) + 1
            log.info("%s/%s#%d %s -> %s", args.owner, repo, num, pr.get("title"), outcome)

    log.info("Run summary: %s", json.dumps(counts, sort_keys=True))
    return 0


if __name__ == "__main__":
    sys.exit(main())

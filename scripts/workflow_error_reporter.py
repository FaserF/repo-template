#!/usr/bin/env python3
"""Intelligent Template-Workflow Failure Classifier & Deduplicated Issue Reporter."""

from __future__ import annotations

import argparse
import datetime
import hashlib
import io
import json
import logging
import os
import re
import subprocess
import sys
import zipfile
from dataclasses import dataclass
from typing import Any

__version__ = "12.6.10"

log = logging.getLogger("workflow_error_reporter")
logging.basicConfig(
    level=logging.INFO, format="%(asctime)s [%(levelname)s] %(message)s"
)

TEMPLATE_REPO = "FaserF/repo-template"
MAX_NEW_ISSUES_PER_RUN = 3

# Patterns that indicate a bug inside repo-template itself (not target repo code/config)
TEMPLATE_BUG_PATTERNS: list[tuple[str, re.Pattern[str]]] = [
    (
        "workflow_syntax",
        re.compile(
            r"Invalid workflow file|Unrecognized named-value|workflow_call",
            re.IGNORECASE,
        ),
    ),
    (
        "broken_action_ref",
        re.compile(
            r"Unable to resolve action `[^`]+`|Error: Can't find 'action\.yml'",
            re.IGNORECASE,
        ),
    ),
    (
        "template_script_crash",
        re.compile(
            r"Traceback \(most recent call last\).*?(?:/tmp/fleet-scripts/|\.repo-template/scripts/|render_readme\.py|render_pages\.py|release_details\.py|version_manager\.py|fleet_template_sync\.py)",
            re.IGNORECASE | re.DOTALL,
        ),
    ),
    (
        "template_shell_error",
        re.compile(
            r"unbound variable|unexpected EOF while looking for matching", re.IGNORECASE
        ),
    ),
]

# Patterns that clearly belong to the target repo's own code, tests, or secrets
REPO_FAILURE_PATTERNS: list[re.Pattern[str]] = [
    re.compile(
        r"FAILED tests/|AssertionError|pytest|vitest|npm ERR!|tsc --noEmit|mypy|ruff check",
        re.IGNORECASE,
    ),
    re.compile(
        r"hassfest|hacs/action|BOT_APP_ID or BOT_PRIVATE_KEY secret is missing",
        re.IGNORECASE,
    ),
]


@dataclass(frozen=True)
class FailureClassification:
    kind: str  # "template_bug" | "repo_failure"
    category: str
    fingerprint: str
    excerpt: str


def classify_failure(
    workflow_name: str, log_text: str, failed_step: str = ""
) -> FailureClassification:
    """Classify whether a failed run is a template workflow bug or a target repo failure."""
    for cat, pat in TEMPLATE_BUG_PATTERNS:
        m = pat.search(log_text)
        if m:
            sig_src = f"{workflow_name}:{cat}:{failed_step}"
            digest = hashlib.sha256(sig_src.encode("utf-8")).hexdigest()[:12]
            excerpt = m.group(0).strip().splitlines()[-1][:240]
            return FailureClassification(
                kind="template_bug",
                category=cat,
                fingerprint=f"wf-err:{cat}:{digest}",
                excerpt=excerpt,
            )

    for pat in REPO_FAILURE_PATTERNS:
        if pat.search(log_text):
            return FailureClassification(
                kind="repo_failure",
                category="target_repo_check",
                fingerprint="",
                excerpt="",
            )

    return FailureClassification(
        kind="repo_failure",
        category="unclassified_non_template",
        fingerprint="",
        excerpt="",
    )


def _gh_api(endpoint: str) -> Any:
    res = subprocess.run(
        ["gh", "api", endpoint],
        capture_output=True,
        text=True,
        timeout=30,
        check=False,
    )
    if res.returncode != 0 or not res.stdout.strip():
        return None
    try:
        return json.loads(res.stdout)
    except json.JSONDecodeError:
        return None


def _gh_text(endpoint: str) -> str:
    res = subprocess.run(
        ["gh", "api", endpoint],
        capture_output=True,
        text=False,
        timeout=30,
        check=False,
    )
    if res.returncode != 0 or not res.stdout:
        return ""
    raw = res.stdout
    if raw[:4] == b"PK\x03\x04":
        chunks: list[str] = []
        try:
            with zipfile.ZipFile(io.BytesIO(raw)) as zf:
                for name in zf.namelist():
                    if name.endswith((".txt", ".log")):
                        chunks.append(zf.read(name).decode("utf-8", errors="replace"))
            return "\n".join(chunks)
        except zipfile.BadZipFile as exc:
            log.debug("Invalid zip payload for %s: %s", endpoint, exc)
    return raw.decode("utf-8", errors="replace")


def upsert_template_issue(
    *,
    existing_issues: list[dict[str, Any]],
    classification: FailureClassification,
    repo_full_name: str,
    workflow_name: str,
    run_url: str,
    dry_run: bool,
) -> str:
    """Create or in-place update a deduplicated issue without comment spam. Returns action taken."""
    marker = f"<!-- wf-fingerprint:{classification.fingerprint} -->"
    row = f"| `{repo_full_name}` | `{workflow_name}` | [View Run]({run_url}) |"
    now = datetime.datetime.now(datetime.UTC)

    for issue in existing_issues:
        body = str(issue.get("body") or "")
        if marker not in body:
            continue
        if issue.get("state") == "closed":
            closed_at = str(issue.get("closed_at") or "")
            if closed_at:
                try:
                    dt = datetime.datetime.fromisoformat(closed_at)
                    if (now - dt).days < 7:
                        return "skipped_recently_closed"
                except ValueError:
                    return "skipped_recently_closed"
            continue

        if run_url in body or f"`{repo_full_name}`" in body:
            return "already_tracked"

        updated_body = body.rstrip() + f"\n{row}\n"
        if not dry_run:
            subprocess.run(
                [
                    "gh",
                    "issue",
                    "edit",
                    str(issue["number"]),
                    "--repo",
                    TEMPLATE_REPO,
                    "--body",
                    updated_body,
                ],
                check=False,
                capture_output=True,
            )
        return "updated_existing"

    title = f"[Workflow Bug] {classification.category} in {workflow_name}"
    body = (
        f"{marker}\n"
        f"## Automated Template Workflow Bug Report\n\n"
        f"- **Category**: `{classification.category}`\n"
        f"- **Workflow**: `{workflow_name}`\n"
        f"- **Excerpt**: `{classification.excerpt}`\n\n"
        f"### Affected Runs\n\n"
        f"| Repository | Workflow | Run |\n"
        f"| :--- | :--- | :--- |\n"
        f"{row}\n"
    )
    if not dry_run:
        subprocess.run(
            [
                "gh",
                "issue",
                "create",
                "--repo",
                TEMPLATE_REPO,
                "--title",
                title,
                "--body",
                body,
                "--label",
                "workflow-bug,automated",
            ],
            check=False,
            capture_output=True,
        )
    return "created"


def scan_repositories(repos: list[str], *, dry_run: bool = True) -> dict[str, int]:
    existing = (
        _gh_api(
            f"repos/{TEMPLATE_REPO}/issues?state=all&labels=workflow-bug&per_page=50"
        )
        or []
    )
    stats = {
        "scanned": 0,
        "created": 0,
        "updated": 0,
        "ignored": 0,
        "billing_dispatched": 0,
    }
    created_count = 0
    billing_alert_sent = False

    for repo in repos:
        stats["scanned"] += 1
        runs_data = _gh_api(f"repos/{repo}/actions/runs?status=failure&per_page=8")
        runs = (runs_data or {}).get("workflow_runs") or []
        for run in runs:
            wf_name = str(run.get("name") or run.get("path") or "unknown")
            run_id = run.get("id")
            run_url = str(run.get("html_url") or "")
            if not run_id:
                continue
            jobs_data = _gh_api(f"repos/{repo}/actions/runs/{run_id}/jobs")
            jobs = (jobs_data or {}).get("jobs") or []
            failed_step = ""
            for j in jobs:
                if j.get("conclusion") == "failure":
                    for st in j.get("steps") or []:
                        if st.get("conclusion") == "failure":
                            failed_step = str(st.get("name") or "")
                            break
                    if failed_step:
                        break
            logs = _gh_text(f"repos/{repo}/actions/runs/{run_id}/logs")
            if (
                not billing_alert_sent
                and not dry_run
                and re.search(
                    r"recent account payments have failed|spending limit needs to be increased|used all of your included.*minutes",
                    logs,
                    re.IGNORECASE,
                )
            ):
                subprocess.run(
                    [
                        "gh",
                        "api",
                        "-X",
                        "POST",
                        f"repos/{TEMPLATE_REPO}/dispatches",
                        "-f",
                        "event_type=billing_limit_hit",
                    ],
                    check=False,
                    capture_output=True,
                )
                billing_alert_sent = True
                stats["billing_dispatched"] = 1
                log.warning(
                    "Detected billing limit in %s run %s; dispatched billing_limit_hit",
                    repo,
                    run_id,
                )
            clf = classify_failure(wf_name, logs, failed_step)
            if clf.kind != "template_bug":
                stats["ignored"] += 1
                continue
            if created_count >= MAX_NEW_ISSUES_PER_RUN:
                break
            action = upsert_template_issue(
                existing_issues=existing,
                classification=clf,
                repo_full_name=repo,
                workflow_name=wf_name,
                run_url=run_url,
                dry_run=dry_run,
            )
            if action == "created":
                created_count += 1
                stats["created"] += 1
            elif action == "updated_existing":
                stats["updated"] += 1
    return stats


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--repos",
        nargs="*",
        help="Repositories to scan (default: all non-fork FaserF repos)",
    )
    parser.add_argument(
        "--dry-run", action="store_true", help="Do not create or edit GitHub issues"
    )
    args = parser.parse_args(argv)

    repos = args.repos
    if not repos:
        owner = os.environ.get("GITHUB_REPOSITORY_OWNER", "FaserF")
        res = subprocess.run(
            [
                "gh",
                "repo",
                "list",
                owner,
                "--limit",
                "100",
                "--json",
                "nameWithOwner,isFork,isArchived",
            ],
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode != 0:
            log.error("Failed to list repositories: %s", res.stderr)
            return 1
        repos = [
            r["nameWithOwner"]
            for r in json.loads(res.stdout or "[]")
            if not r.get("isFork") and not r.get("isArchived")
        ]

    stats = scan_repositories(repos, dry_run=args.dry_run)
    log.info("Workflow health scan complete: %s", stats)
    return 0


if __name__ == "__main__":
    sys.exit(main())

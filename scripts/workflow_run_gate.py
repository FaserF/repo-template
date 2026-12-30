#!/usr/bin/env python3
"""Lightweight GitHub Actions run gate to skip redundant or too-frequent runs.

Modes:
  - ``unchanged``: skip if ``HEAD`` matches the last successful run's ``head_sha``.
  - ``daily-if-changed``: skip if ``HEAD`` matches the last successful run's
    ``head_sha`` OR if a successful run already completed within ``--min-hours``.

Fails open (``should_run=true``) when the GitHub API or token is unavailable so
workflows never silently stop running on transient API errors.
"""

from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path
from typing import Any

__version__ = "12.6.10"


def _parse_iso(value: str) -> dt.datetime | None:
    if not value:
        return None
    try:
        parsed = dt.datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        return None
    if parsed.tzinfo is None:
        parsed = parsed.replace(tzinfo=dt.UTC)
    return parsed


def _write_output(path: str | None, should_run: bool, reason: str) -> None:
    flag = "true" if should_run else "false"
    if path:
        with Path(path).open("a", encoding="utf-8") as handle:
            handle.write(f"should_run={flag}\n")
            handle.write(f"reason={reason}\n")
    status = "RUN" if should_run else "SKIP"
    print(f"::notice::workflow_run_gate={status} ({reason})")


def evaluate_runs(
    runs: list[dict[str, Any]],
    *,
    mode: str,
    current_sha: str,
    current_run_id: str = "",
    min_hours: float = 24.0,
    now: dt.datetime | None = None,
) -> tuple[bool, str]:
    """Return ``(should_run, reason)`` from a list of GitHub workflow runs."""
    candidates = [
        r
        for r in runs
        if r.get("status") == "completed"
        and r.get("conclusion") == "success"
        and str(r.get("id", "")) != str(current_run_id)
    ]
    if not candidates:
        return True, "no prior successful run found"

    candidates.sort(
        key=lambda r: (
            _parse_iso(str(r.get("created_at") or ""))
            or dt.datetime.min.replace(tzinfo=dt.UTC)
        ),
        reverse=True,
    )
    last = candidates[0]
    last_sha = str(last.get("head_sha") or "")
    if current_sha and last_sha and last_sha == current_sha:
        return False, f"unchanged since last green run ({last_sha[:7]})"

    if mode == "daily-if-changed":
        created_at = _parse_iso(str(last.get("created_at") or ""))
        ref_now = now or dt.datetime.now(dt.UTC)
        if created_at is not None:
            age_hours = (ref_now - created_at).total_seconds() / 3600.0
            if age_hours < min_hours:
                return (
                    False,
                    f"green run completed {age_hours:.1f}h ago (< {min_hours:.1f}h cooldown)",
                )

    return True, "changes detected and gate satisfied"


def _fetch_runs(
    *,
    api_url: str,
    repo: str,
    workflow: str,
    branch: str,
    token: str,
) -> list[dict[str, Any]]:
    params = urllib.parse.urlencode(
        {
            "status": "success",
            "per_page": "10",
            **({"branch": branch} if branch else {}),
        }
    )
    wf_encoded = urllib.parse.quote(workflow, safe="")
    url = f"{api_url.rstrip('/')}/repos/{repo}/actions/workflows/{wf_encoded}/runs?{params}"
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, headers=headers)
    with urllib.request.urlopen(req, timeout=15) as resp:  # noqa: S310
        payload = json.loads(resp.read().decode("utf-8"))
    return list(payload.get("workflow_runs") or [])


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--mode",
        choices=("unchanged", "daily-if-changed"),
        default="unchanged",
    )
    parser.add_argument("--workflow", required=True, help="Workflow filename or ID")
    parser.add_argument("--min-hours", type=float, default=24.0)
    parser.add_argument("--branch", default=os.environ.get("GITHUB_REF_NAME", ""))
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    parser.add_argument("--sha", default=os.environ.get("GITHUB_SHA", ""))
    parser.add_argument("--run-id", default=os.environ.get("GITHUB_RUN_ID", ""))
    args = parser.parse_args(argv)

    output_path = os.environ.get("GITHUB_OUTPUT")
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
    api_url = os.environ.get("GITHUB_API_URL", "https://api.github.com")

    if not args.repo:
        _write_output(output_path, True, "missing GITHUB_REPOSITORY; failing open")
        return 0

    try:
        runs = _fetch_runs(
            api_url=api_url,
            repo=args.repo,
            workflow=args.workflow,
            branch=args.branch,
            token=token,
        )
    except (urllib.error.URLError, TimeoutError, ValueError, OSError) as exc:
        print(f"::warning::workflow_run_gate API check failed ({exc}); failing open.")
        _write_output(output_path, True, "api check unavailable; failing open")
        return 0

    should_run, reason = evaluate_runs(
        runs,
        mode=args.mode,
        current_sha=args.sha,
        current_run_id=args.run_id,
        min_hours=args.min_hours,
    )
    _write_output(output_path, should_run, reason)
    return 0


if __name__ == "__main__":
    sys.exit(main())

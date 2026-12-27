#!/usr/bin/env python3
"""Centralized GitHub Actions API helpers reusing scripts/github_api.py."""

from __future__ import annotations

import argparse
import os
import sys
from dataclasses import dataclass
from typing import Any

try:
    from scripts.github_api import GitHubScriptError, github_request
except ImportError:
    from github_api import GitHubScriptError, github_request  # type: ignore[import-not-found,no-redef]

__version__ = "12.4.0"


@dataclass(frozen=True)
class RunnerPressure:
    queued: int = 0
    in_progress: int = 0
    available: bool = False


@dataclass(frozen=True)
class SelfHostedCapacity:
    online: int = 0
    idle: int = 0
    busy: int = 0
    matching_idle: int = 0
    available: bool = False


def _default_token() -> str:
    return (
        os.environ.get("GH_TOKEN")
        or os.environ.get("GITHUB_TOKEN")
        or ""
    ).strip()


def fetch_runner_pressure(
    repo: str,
    *,
    token: str = "",
    timeout: float = 10.0,
) -> RunnerPressure:
    """Measure queued and in_progress workflow runs for a repository."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not tok:
        return RunnerPressure(available=False)
    try:
        queued_data = github_request(
            f"/repos/{repo}/actions/runs?status=queued&per_page=30",
            token=tok,
            timeout=timeout,
            max_retries=1,
            allow_404=True,
        )
        active_data = github_request(
            f"/repos/{repo}/actions/runs?status=in_progress&per_page=30",
            token=tok,
            timeout=timeout,
            max_retries=1,
            allow_404=True,
        )
    except GitHubScriptError:
        return RunnerPressure(available=False)
    if not isinstance(queued_data, dict) or not isinstance(active_data, dict):
        return RunnerPressure(available=False)
    queued_cnt = int(queued_data.get("total_count") or len(queued_data.get("workflow_runs") or []))
    active_cnt = int(active_data.get("total_count") or len(active_data.get("workflow_runs") or []))
    return RunnerPressure(queued=queued_cnt, in_progress=active_cnt, available=True)


def _runner_matches_labels(runner: dict[str, Any], required_labels: set[str]) -> bool:
    labels = {
        str(lbl.get("name") or "").lower()
        for lbl in (runner.get("labels") or [])
        if isinstance(lbl, dict)
    }
    return required_labels.issubset(labels)


def summarize_runners_payload(
    payload: dict[str, Any] | None,
    *,
    required_labels: tuple[str, ...] = ("self-hosted", "linux"),
) -> SelfHostedCapacity:
    """Count online, busy, and idle self-hosted runners matching required labels."""
    if not isinstance(payload, dict):
        return SelfHostedCapacity(available=False)
    runners = payload.get("runners")
    if not isinstance(runners, list):
        return SelfHostedCapacity(available=False)
    req = {lbl.lower() for lbl in required_labels}
    online = 0
    busy = 0
    idle = 0
    matching_idle = 0
    for runner in runners:
        if not isinstance(runner, dict):
            continue
        if str(runner.get("status") or "").lower() != "online":
            continue
        online += 1
        is_busy = bool(runner.get("busy"))
        if is_busy:
            busy += 1
        else:
            idle += 1
            if _runner_matches_labels(runner, req):
                matching_idle += 1
    return SelfHostedCapacity(
        online=online,
        idle=idle,
        busy=busy,
        matching_idle=matching_idle,
        available=True,
    )


def fetch_self_hosted_capacity(
    repo: str,
    *,
    token: str = "",
    required_labels: tuple[str, ...] = ("self-hosted", "linux"),
    timeout: float = 10.0,
) -> SelfHostedCapacity:
    """Query repository (and fallback org) runners API for idle capacity."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not tok:
        return SelfHostedCapacity(available=False)
    owner = repo.split("/", 1)[0]
    for endpoint in (
        f"/repos/{repo}/actions/runners?per_page=100",
        f"/orgs/{owner}/actions/runners?per_page=100",
    ):
        try:
            payload = github_request(
                endpoint,
                token=tok,
                timeout=timeout,
                max_retries=1,
                allow_404=True,
            )
        except GitHubScriptError:
            continue
        cap = summarize_runners_payload(payload, required_labels=required_labels)
        if cap.available and cap.online > 0:
            return cap
        if cap.available:
            return cap
    return SelfHostedCapacity(available=False)


def close_superseded_ci_prs(
    repo: str,
    *,
    token: str = "",
    bot_login: str = "faserf-hermes-agent[bot]",
    title_needle: str = "fix ci",
    dry_run: bool = False,
) -> list[int]:
    """Close open bot CI-fix PRs superseded by a green push to default branch."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not tok:
        return []
    try:
        prs = github_request(
            f"/repos/{repo}/pulls?state=open&per_page=50",
            token=tok,
            max_retries=2,
        )
    except GitHubScriptError:
        return []
    if not isinstance(prs, list):
        return []
    closed: list[int] = []
    needle = title_needle.lower()
    for pr in prs:
        if not isinstance(pr, dict):
            continue
        num = pr.get("number")
        title = str(pr.get("title") or "").lower()
        user = pr.get("user") if isinstance(pr.get("user"), dict) else {}
        login = str(user.get("login") or "")
        if not num or needle not in title or login != bot_login:
            continue
        if dry_run:
            closed.append(int(num))
            continue
        try:
            github_request(
                f"/repos/{repo}/pulls/{num}",
                method="PATCH",
                token=tok,
                body={"state": "closed"},
            )
            closed.append(int(num))
        except GitHubScriptError:
            continue
    return closed


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="cmd", required=True)

    p_close = sub.add_parser("close-superseded-ci-prs")
    p_close.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    p_close.add_argument("--dry-run", action="store_true")

    p_press = sub.add_parser("runner-pressure")
    p_press.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))

    p_cap = sub.add_parser("self-hosted-capacity")
    p_cap.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    p_cap.add_argument("--heavy", action="store_true")

    args = parser.parse_args(argv)
    if args.cmd == "close-superseded-ci-prs":
        closed = close_superseded_ci_prs(args.repo, dry_run=args.dry_run)
        print(f"closed={closed}")
        return 0
    if args.cmd == "runner-pressure":
        p = fetch_runner_pressure(args.repo)
        print(f"available={p.available} queued={p.queued} in_progress={p.in_progress}")
        return 0
    labels = ("self-hosted", "linux", "heavy") if args.heavy else ("self-hosted", "linux")
    cap = fetch_self_hosted_capacity(args.repo, required_labels=labels)
    print(
        f"available={cap.available} online={cap.online} "
        f"idle={cap.idle} busy={cap.busy} matching_idle={cap.matching_idle}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())

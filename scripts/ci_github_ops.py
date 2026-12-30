#!/usr/bin/env python3
"""Centralized GitHub Actions API helpers reusing scripts/github_api.py."""

from __future__ import annotations

import argparse
import json
import os
import sys
from dataclasses import dataclass
from pathlib import Path
from typing import Any
from urllib.parse import quote

try:
    from scripts.github_api import GitHubScriptError, github_request
except ImportError:
    from github_api import GitHubScriptError, github_request  # type: ignore[import-not-found,no-redef]

__version__ = "12.6.10"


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


def fetch_latest_release(repo: str, *, token: str = "", timeout: float = 15.0) -> dict[str, Any]:
    """Return latest published release metadata for a repository."""
    tok = token or _default_token()
    if not repo or "/" not in repo:
        return {}
    data = github_request(
        f"/repos/{repo}/releases/latest",
        token=tok,
        timeout=timeout,
        max_retries=2,
        allow_404=True,
    )
    if not isinstance(data, dict):
        return {}
    return {
        "tag_name": str(data.get("tag_name") or ""),
        "name": str(data.get("name") or ""),
        "html_url": str(data.get("html_url") or ""),
        "published_at": str(data.get("published_at") or ""),
        "body": str(data.get("body") or ""),
    }


def tag_has_release(repo: str, tag: str, *, token: str = "", timeout: float = 10.0) -> bool:
    """Return True if a GitHub Release exists for the given tag."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not tag:
        return False
    encoded = quote(tag, safe="")
    data = github_request(
        f"/repos/{repo}/releases/tags/{encoded}",
        token=tok,
        timeout=timeout,
        max_retries=1,
        allow_404=True,
    )
    return isinstance(data, dict) and bool(data.get("id"))


def upsert_pr(
    repo: str,
    *,
    head: str,
    base: str,
    title: str,
    body: str = "",
    labels: list[str] | None = None,
    token: str = "",
    timeout: float = 15.0,
) -> dict[str, Any]:
    """Create or update an open pull request for `head` -> `base`."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not head or not base or not tok:
        raise RuntimeError("upsert-pr requires --repo, --head, --base, and GH_TOKEN/GITHUB_TOKEN")
    owner = repo.split("/", 1)[0]
    head_ref = head if ":" in head else f"{owner}:{head}"
    existing = github_request(
        f"/repos/{repo}/pulls?state=open&head={quote(head_ref, safe=':')}&base={quote(base, safe='')}",
        token=tok,
        timeout=timeout,
        max_retries=2,
    )
    if isinstance(existing, list) and existing:
        pr = existing[0]
        num = int(pr["number"])
        updated = github_request(
            f"/repos/{repo}/pulls/{num}",
            method="PATCH",
            token=tok,
            body={"title": title, "body": body},
            timeout=timeout,
        )
        pr_data = updated if isinstance(updated, dict) else pr
        action = "updated"
    else:
        created = github_request(
            f"/repos/{repo}/pulls",
            method="POST",
            token=tok,
            body={"title": title, "head": head, "base": base, "body": body},
            timeout=timeout,
        )
        pr_data = created if isinstance(created, dict) else {}
        action = "created"
    pr_num = pr_data.get("number")
    if pr_num and labels:
        github_request(
            f"/repos/{repo}/issues/{pr_num}/labels",
            method="POST",
            token=tok,
            body={"labels": labels},
            timeout=timeout,
        )
    return {
        "action": action,
        "number": pr_num,
        "html_url": str(pr_data.get("html_url") or ""),
    }


def check_ci_green_on_sha(
    repo: str,
    sha: str,
    *,
    workflow: str = "ci.yml",
    token: str = "",
    timeout: float = 15.0,
    allowed_events: set[str] | frozenset[str] | tuple[str, ...] | None = None,
) -> dict[str, Any]:
    """Return {green: bool, run_id: int|None, run_number: int|None, event: str} for exact SHA."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not sha or not tok:
        return {"green": False, "run_id": None, "run_number": None, "event": ""}
    try:
        data = github_request(
            f"/repos/{repo}/actions/workflows/{workflow}/runs?head_sha={sha}&status=completed&per_page=10",
            token=tok,
            timeout=timeout,
        )
    except Exception:  # noqa: BLE001
        return {"green": False, "run_id": None, "run_number": None, "event": ""}
    runs = data.get("workflow_runs") if isinstance(data, dict) else []
    for run in runs or []:
        if not isinstance(run, dict) or run.get("conclusion") != "success":
            continue
        event = str(run.get("event") or "")
        if allowed_events is not None and event not in allowed_events:
            continue
        return {
            "green": True,
            "run_id": run.get("id"),
            "run_number": run.get("run_number"),
            "event": event,
        }
    return {"green": False, "run_id": None, "run_number": None, "event": ""}


def dispatch_repo(
    repo: str,
    *,
    event_type: str,
    payload: dict[str, Any] | None = None,
    token: str = "",
    timeout: float = 15.0,
) -> dict[str, Any]:
    """Send a repository_dispatch event to `repo`."""
    tok = token or _default_token()
    if not repo or "/" not in repo or not event_type or not tok:
        raise RuntimeError("dispatch-repo requires --repo, --event-type, and GH_TOKEN/GITHUB_TOKEN")
    github_request(
        f"/repos/{repo}/dispatches",
        method="POST",
        token=tok,
        body={"event_type": event_type, "client_payload": payload or {}},
        timeout=timeout,
    )
    return {"dispatched": True, "repo": repo, "event_type": event_type}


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

    p_rel = sub.add_parser("latest-release")
    p_rel.add_argument("--repo", required=True)

    p_tag = sub.add_parser("tag-has-release")
    p_tag.add_argument("--repo", required=True)
    p_tag.add_argument("--tag", required=True)

    p_pr = sub.add_parser("upsert-pr")
    p_pr.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    p_pr.add_argument("--head", required=True)
    p_pr.add_argument("--base", default="main")
    p_pr.add_argument("--title", required=True)
    p_pr.add_argument("--body", default="")
    p_pr.add_argument("--body-file", default="")
    p_pr.add_argument("--labels", default="")

    p_disp = sub.add_parser("dispatch-repo")
    p_disp.add_argument("--repo", required=True)
    p_disp.add_argument("--event-type", required=True)
    p_disp.add_argument("--payload-json", default="{}")

    p_green = sub.add_parser("ci-green-on-sha")
    p_green.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", ""))
    p_green.add_argument("--sha", required=True)
    p_green.add_argument("--workflow", default="ci.yml")
    p_green.add_argument("--github-output", default="")

    args = parser.parse_args(argv)
    if args.cmd == "close-superseded-ci-prs":
        closed = close_superseded_ci_prs(args.repo, dry_run=args.dry_run)
        print(f"closed={closed}")
        return 0
    if args.cmd == "runner-pressure":
        p = fetch_runner_pressure(args.repo)
        print(f"available={p.available} queued={p.queued} in_progress={p.in_progress}")
        return 0
    if args.cmd == "self-hosted-capacity":
        labels = ("self-hosted", "linux", "heavy") if args.heavy else ("self-hosted", "linux")
        cap = fetch_self_hosted_capacity(args.repo, required_labels=labels)
        print(
            f"available={cap.available} online={cap.online} "
            f"idle={cap.idle} busy={cap.busy} matching_idle={cap.matching_idle}"
        )
        return 0
    if args.cmd == "latest-release":
        print(json.dumps(fetch_latest_release(args.repo)))
        return 0
    if args.cmd == "tag-has-release":
        print("true" if tag_has_release(args.repo, args.tag) else "false")
        return 0
    if args.cmd == "upsert-pr":
        body = Path(args.body_file).read_text(encoding="utf-8") if args.body_file else args.body
        lbls = [x.strip() for x in args.labels.split(",") if x.strip()]
        res = upsert_pr(
            args.repo,
            head=args.head,
            base=args.base,
            title=args.title,
            body=body,
            labels=lbls or None,
        )
        print(json.dumps(res))
        return 0
    if args.cmd == "ci-green-on-sha":
        res = check_ci_green_on_sha(args.repo, args.sha, workflow=args.workflow)
        if args.github_output:
            with open(args.github_output, "a", encoding="utf-8") as fh:
                fh.write(f"green={'true' if res['green'] else 'false'}\n")
                fh.write(f"run_id={res['run_id'] or ''}\n")
        print(f"green={'true' if res['green'] else 'false'} run_id={res['run_id'] or ''} event={res['event']}")
        return 0
    payload = json.loads(args.payload_json or "{}")
    res = dispatch_repo(args.repo, event_type=args.event_type, payload=payload)
    print(json.dumps(res))
    return 0


if __name__ == "__main__":
    sys.exit(main())

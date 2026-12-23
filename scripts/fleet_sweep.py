#!/usr/bin/env python3
"""Centralized fleet sweep replacing per-repo close-fixed-issues & maintenance crons."""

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

import yaml

__version__ = "8.7.1"

API_BASE = "https://api.github.com"
THREE_WEEKS_DAYS = 21
DEFAULT_RETAIN_DAYS = 30
KEEP_MIN_RUNS = 5


def _gh_request(
    token: str,
    method: str,
    path: str,
    *,
    body: dict[str, Any] | None = None,
) -> Any:
    url = path if path.startswith("http") else f"{API_BASE}{path}"
    headers = {
        "Accept": "application/vnd.github+json",
        "Authorization": f"Bearer {token}",
        "User-Agent": "FaserF-Fleet-Sweep/1.0",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    data = json.dumps(body).encode("utf-8") if body is not None else None
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=30) as resp:
        raw = resp.read()
        if not raw:
            return None
        return json.loads(raw.decode("utf-8"))


def _gh_paginate(token: str, path: str, *, item_key: str | None = None) -> list[Any]:
    items: list[Any] = []
    sep = "&" if "?" in path else "?"
    page = 1
    while page <= 10:
        data = _gh_request(token, "GET", f"{path}{sep}per_page=100&page={page}")
        batch = data.get(item_key, []) if item_key and isinstance(data, dict) else data
        if not isinstance(batch, list) or not batch:
            break
        items.extend(batch)
        if len(batch) < 100:
            break
        page += 1
    return items


def _parse_iso(ts: str | None) -> dt.datetime | None:
    if not ts:
        return None
    try:
        return dt.datetime.fromisoformat(ts.replace("Z", "+00:00"))
    except ValueError:
        return None


def load_active_repos(manifest_path: Path, owner_override: str = "") -> list[str]:
    """Load active fleet repositories from fleet.yml."""
    raw = yaml.safe_load(manifest_path.read_text(encoding="utf-8")) or {}
    owner = owner_override or str(raw.get("owner") or "").strip()
    excluded = {str(r).strip().lower() for r in (raw.get("exclude") or [])}
    ignored = {
        str(entry.get("name") if isinstance(entry, dict) else entry).strip().lower()
        for entry in (raw.get("ignored") or [])
    }
    repos: list[str] = []
    for entry in raw.get("repos") or []:
        name = str(entry.get("name") if isinstance(entry, dict) else entry).strip()
        if not name or name.lower() in excluded or name.lower() in ignored:
            continue
        if isinstance(entry, dict) and (
            entry.get("deprecated") is True or entry.get("fork") is True
        ):
            continue
        repos.append(name if "/" in name else f"{owner}/{name}")
    return repos


def sweep_fixed_issues(
    token: str,
    full_repo: str,
    *,
    now: dt.datetime,
    inactive_days: int = THREE_WEEKS_DAYS,
    dry_run: bool = False,
) -> int:
    """Close open issues labeled *fixed* with no non-maintainer activity for inactive_days."""
    owner = full_repo.split("/", 1)[0].lower()
    cutoff = now - dt.timedelta(days=inactive_days)
    closed = 0
    issues = _gh_paginate(token, f"/repos/{full_repo}/issues?state=open")
    for issue in issues:
        if "pull_request" in issue:
            continue
        labels = [
            str(lbl.get("name", "") if isinstance(lbl, dict) else lbl).lower()
            for lbl in (issue.get("labels") or [])
        ]
        if not any("fixed" in name for name in labels):
            continue
        num = issue["number"]
        fixed_at: dt.datetime | None = None
        events = _gh_paginate(token, f"/repos/{full_repo}/issues/{num}/events")
        for ev in events:
            if (
                ev.get("event") == "labeled"
                and isinstance(ev.get("label"), dict)
                and "fixed" in str(ev["label"].get("name", "")).lower()
            ):
                ev_time = _parse_iso(ev.get("created_at"))
                if ev_time and (fixed_at is None or ev_time > fixed_at):
                    fixed_at = ev_time
        if fixed_at is None:
            fixed_at = _parse_iso(issue.get("created_at"))
        if fixed_at is None or fixed_at > cutoff:
            continue

        comments = _gh_paginate(token, f"/repos/{full_repo}/issues/{num}/comments")
        recent_user_reply = False
        for c in comments:
            user = c.get("user") or {}
            login = str(user.get("login", "")).lower()
            if user.get("type") == "Bot" or login.endswith("[bot]") or login == owner:
                continue
            c_time = _parse_iso(c.get("created_at"))
            if c_time and c_time > fixed_at:
                recent_user_reply = True
                break
        if recent_user_reply:
            continue

        if not dry_run:
            _gh_request(
                token,
                "POST",
                f"/repos/{full_repo}/issues/{num}/comments",
                body={
                    "body": (
                        f"Closing this issue automatically after {inactive_days} days "
                        "without further feedback since it was marked as fixed. "
                        "Feel free to reopen or comment if the issue persists."
                    )
                },
            )
            _gh_request(
                token,
                "PATCH",
                f"/repos/{full_repo}/issues/{num}",
                body={"state": "closed", "state_reason": "completed"},
            )
        closed += 1
    return closed


def sweep_old_runs_and_artifacts(
    token: str,
    full_repo: str,
    *,
    now: dt.datetime,
    retain_days: int = DEFAULT_RETAIN_DAYS,
    keep_min: int = KEEP_MIN_RUNS,
    dry_run: bool = False,
) -> tuple[int, int]:
    """Delete workflow runs and artifacts older than retain_days, keeping keep_min newest."""
    cutoff = now - dt.timedelta(days=retain_days)
    runs_deleted = 0
    arts_deleted = 0

    runs = _gh_paginate(
        token,
        f"/repos/{full_repo}/actions/runs?status=completed",
        item_key="workflow_runs",
    )
    runs.sort(key=lambda r: r.get("created_at") or "", reverse=True)
    for run in runs[keep_min:]:
        created = _parse_iso(run.get("created_at"))
        if created is None or created >= cutoff:
            continue
        run_id = run["id"]
        if not dry_run:
            try:
                _gh_request(
                    token, "DELETE", f"/repos/{full_repo}/actions/runs/{run_id}"
                )
                runs_deleted += 1
            except urllib.error.HTTPError as exc:
                print(
                    f"::warning::Failed deleting run {run_id} in {full_repo}: {exc.code}"
                )
        else:
            runs_deleted += 1

    artifacts = _gh_paginate(
        token, f"/repos/{full_repo}/actions/artifacts", item_key="artifacts"
    )
    artifacts.sort(key=lambda a: a.get("created_at") or "", reverse=True)
    for art in artifacts[keep_min:]:
        if art.get("expired"):
            continue
        created = _parse_iso(art.get("created_at"))
        if created is None or created >= cutoff:
            continue
        art_id = art["id"]
        if not dry_run:
            try:
                _gh_request(
                    token, "DELETE", f"/repos/{full_repo}/actions/artifacts/{art_id}"
                )
                arts_deleted += 1
            except urllib.error.HTTPError as exc:
                print(
                    f"::warning::Failed deleting artifact {art_id} in {full_repo}: {exc.code}"
                )
        else:
            arts_deleted += 1

    return runs_deleted, arts_deleted


def _write_summary(rows: list[str]) -> None:
    summary_file = os.environ.get("GITHUB_STEP_SUMMARY")
    if not summary_file:
        return
    header = [
        "### Fleet Sweep Summary",
        "",
        "| Repository | Fixed Issues Closed | Runs Pruned | Artifacts Pruned | Status |",
        "| --- | ---: | ---: | ---: | --- |",
    ]
    with open(summary_file, "a", encoding="utf-8") as fh:
        fh.write("\n".join(header + rows) + "\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", type=Path, default=Path("fleet.yml"))
    parser.add_argument("--owner", default="")
    parser.add_argument(
        "--mode", choices=("issues", "maintenance", "all"), default="all"
    )
    parser.add_argument("--retain-days", type=int, default=DEFAULT_RETAIN_DAYS)
    parser.add_argument("--inactive-days", type=int, default=THREE_WEEKS_DAYS)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--repo", default="", help="Optional single owner/repo filter")
    args = parser.parse_args(argv)

    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""
    if not token:
        print("::error::GH_TOKEN or GITHUB_TOKEN is required.", file=sys.stderr)
        return 1

    repos = [args.repo] if args.repo else load_active_repos(args.manifest, args.owner)
    now = dt.datetime.now(dt.UTC)
    rows: list[str] = []
    errors = 0

    for repo in repos:
        encoded = urllib.parse.quote(repo, safe="/")
        issues_closed = 0
        runs_del = 0
        arts_del = 0
        status = "ok"
        try:
            if args.mode in ("issues", "all"):
                issues_closed = sweep_fixed_issues(
                    token,
                    encoded,
                    now=now,
                    inactive_days=args.inactive_days,
                    dry_run=args.dry_run,
                )
            if args.mode in ("maintenance", "all"):
                runs_del, arts_del = sweep_old_runs_and_artifacts(
                    token,
                    encoded,
                    now=now,
                    retain_days=args.retain_days,
                    dry_run=args.dry_run,
                )
        except urllib.error.HTTPError as exc:
            status = f"http-{exc.code}"
            if exc.code not in (403, 404):
                errors += 1
        except (urllib.error.URLError, TimeoutError) as exc:
            status = f"net-err ({type(exc).__name__})"
            errors += 1
        rows.append(
            f"| `{repo}` | {issues_closed} | {runs_del} | {arts_del} | {status} |"
        )
        print(
            f"[{repo}] issues_closed={issues_closed} runs_pruned={runs_del} "
            f"artifacts_pruned={arts_del} status={status}"
        )

    _write_summary(rows)
    return 1 if errors else 0


if __name__ == "__main__":
    raise SystemExit(main())

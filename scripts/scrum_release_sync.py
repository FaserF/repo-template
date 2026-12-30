#!/usr/bin/env python3
"""Fail-open release sync: label GitHub issues with fixed:<channel> and promote Cevlon Scrum cards."""

from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.request

__version__ = "12.6.10"

CHANNEL_RANK = {"dev": 1, "beta": 2, "rc": 3, "stable": 4}
FIXED_LABELS = ("fixed:dev", "fixed:beta", "fixed:rc", "fixed:stable")
STATUS_LABELS = ("status:needs-info", "status:ai-ready", "status:in-progress", "status:ai-blocked", "status:in-review")


def _gh_request(method: str, path: str, token: str, payload: dict | None = None) -> tuple[int, dict | list | None]:
    url = f"https://api.github.com/{path.lstrip('/')}"
    headers = {
        "Accept": "application/vnd.github+json",
        "Authorization": f"Bearer {token}",
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "faserf-scrum-release-sync",
    }
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    if data is not None:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=12) as resp:
            raw = resp.read().decode("utf-8")
            return resp.status, (json.loads(raw) if raw.strip() else None)
    except urllib.error.HTTPError as exc:
        return exc.code, None
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError):
        return 0, None


def apply_github_fixed_labels(repo: str, token: str, issue_numbers: list[int], channel: str) -> int:
    """Apply canonical `fixed:<channel>` label monotonically to resolved GitHub issues."""
    if not repo or not token or not issue_numbers:
        return 0
    ch = channel if channel in CHANNEL_RANK else "dev"
    target_label = f"fixed:{ch}"
    updated = 0
    for num in issue_numbers:
        code, data = _gh_request("GET", f"repos/{repo}/issues/{num}", token)
        if code != 200 or not isinstance(data, dict) or data.get("pull_request"):
            continue
        cur_labels = [str(lbl.get("name") or "") for lbl in (data.get("labels") or []) if isinstance(lbl, dict)]
        cur_max = max((CHANNEL_RANK.get(lbl.removeprefix("fixed:"), 0) for lbl in cur_labels if lbl in FIXED_LABELS), default=0)
        if cur_max > CHANNEL_RANK[ch]:
            continue
        next_labels = [lbl for lbl in cur_labels if lbl not in FIXED_LABELS and lbl not in STATUS_LABELS]
        next_labels.append(target_label)
        p_code, _ = _gh_request("PUT", f"repos/{repo}/issues/{num}/labels", token, {"labels": sorted(set(next_labels))})
        if 200 <= p_code < 300:
            updated += 1
    return updated


def promote_scrum_release(
    webhook_url: str,
    webhook_token: str,
    *,
    repo: str,
    version: str,
    channel: str,
    tag: str,
    release_url: str,
    issue_keys: list[str],
) -> bool:
    """Notify Cevlon Scrum Board `/api/scrum/events/release` (fail-open)."""
    base = webhook_url.strip().rstrip("/")
    if not base:
        return False
    url = base if base.endswith("/api/scrum/events/release") else f"{base}/api/scrum/events/release"
    headers = {"Content-Type": "application/json", "User-Agent": "faserf-scrum-release-sync"}
    if webhook_token:
        headers["Authorization"] = f"Bearer {webhook_token}"
        headers["X-Auth-Token"] = webhook_token
    body = json.dumps(
        {
            "repo_full_name": repo,
            "version": version,
            "channel": channel,
            "tag": tag,
            "release_url": release_url,
            "issue_keys": issue_keys,
        }
    ).encode("utf-8")
    req = urllib.request.Request(url, data=body, headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=15) as resp:
            return 200 <= resp.status < 300
    except (urllib.error.HTTPError, urllib.error.URLError, TimeoutError, OSError) as exc:
        print(f"::notice::Scrum release sync skipped (fail-open): {exc}")
        return False


def main() -> int:
    repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
    token = os.environ.get("GH_TOKEN", "").strip()
    version = os.environ.get("RELEASE_VERSION", "").strip()
    tag = os.environ.get("RELEASE_TAG", "").strip()
    channel = (os.environ.get("RELEASE_CHANNEL") or "stable").strip().lower()
    raw_gh = os.environ.get("RESOLVED_GITHUB_ISSUES", "").strip()
    raw_keys = os.environ.get("INTERNAL_ISSUE_KEYS", "").strip()
    gh_nums = [int(x) for x in raw_gh.split(",") if x.strip().isdigit()]
    keys = [x.strip().upper() for x in raw_keys.split(",") if x.strip()]
    release_url = f"https://github.com/{repo}/releases/tag/{tag}" if repo and tag else ""

    labeled = apply_github_fixed_labels(repo, token, gh_nums, channel)
    print(f"Labeled {labeled}/{len(gh_nums)} resolved GitHub issue(s) with fixed:{channel}")

    scrum_url = os.environ.get("CEVLON_SCRUM_WEBHOOK_URL", "").strip()
    scrum_tok = os.environ.get("CEVLON_SCRUM_WEBHOOK_TOKEN", "").strip()
    if scrum_url:
        ok = promote_scrum_release(
            scrum_url,
            scrum_tok,
            repo=repo,
            version=version,
            channel=channel,
            tag=tag,
            release_url=release_url,
            issue_keys=keys,
        )
        print(f"Cevlon Scrum release sync ok={ok} keys={keys}")
    return 0


if __name__ == "__main__":
    sys.exit(main())

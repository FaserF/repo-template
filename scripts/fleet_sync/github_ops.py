"""GitHub clone/PR operations for fleet template sync."""

from __future__ import annotations

import json
import logging
import os
import tempfile
from pathlib import Path
from typing import Any

from .constants import BOT_EMAIL, BOT_NAME, SYNC_BRANCH
from .repo_files import run_cmd
from .summary import build_dynamic_pr_summary
from .sync_apply import apply_sync_to_clone

log = logging.getLogger("fleet_template_sync")


def find_open_template_prs(repo_full_name: str) -> list[dict[str, Any]]:
    """Return open template-sync PRs on ``repo_full_name``, newest first."""
    code, out, _ = run_cmd(
        [
            "gh",
            "pr",
            "list",
            "--repo",
            repo_full_name,
            "--state",
            "open",
            "--limit",
            "100",
            "--json",
            "number,title,body,headRefName,author",
        ]
    )
    if code != 0 or not out:
        return []
    try:
        prs = json.loads(out)
    except json.JSONDecodeError:
        return []
    matched: list[dict[str, Any]] = []
    for pr in prs:
        head = str(pr.get("headRefName") or "")
        title = str(pr.get("title") or "").lower()
        author = str((pr.get("author") or {}).get("login") or "").lower()
        is_bot = "faserf-hermes-agent" in author
        if head == SYNC_BRANCH or (
            is_bot
            and (
                "repo-template" in title
                or "standardize" in title
                or "template" in head.lower()
            )
        ):
            matched.append(pr)
    matched.sort(
        key=lambda p: (
            p.get("headRefName") == SYNC_BRANCH,
            int(p.get("number") or 0),
        ),
        reverse=True,
    )
    return matched


def _fetch_repo_metadata(repo_full_name: str) -> dict[str, Any] | None:
    """Fetch live GitHub repo metadata for centralized README config reconciliation."""
    code, out, _ = run_cmd(
        [
            "gh",
            "repo",
            "view",
            repo_full_name,
            "--json",
            "isPrivate,latestRelease,licenseInfo,homepageUrl,defaultBranchRef",
        ]
    )
    if code != 0 or not out:
        return None
    try:
        data = json.loads(out)
        return data if isinstance(data, dict) else None
    except json.JSONDecodeError:
        return None


def sync_repository(
    repo_full_name: str,
    apply: bool = True,
    sync_tool_version: str = "5.0.0",
) -> bool:
    """Clone, harmonize with FaserF/repo-template, and open or update the sync PR."""
    log.info("Processing repository %s ...", repo_full_name)
    open_prs = find_open_template_prs(repo_full_name)
    primary_pr = open_prs[0] if open_prs else None
    repo_meta = _fetch_repo_metadata(repo_full_name)

    with tempfile.TemporaryDirectory() as tmp_dir:
        clone_path = Path(tmp_dir) / "repo"
        code, _, err = run_cmd(
            ["gh", "repo", "clone", repo_full_name, str(clone_path), "--", "--depth=1"]
        )
        if code != 0:
            log.error("Failed to clone %s: %s", repo_full_name, err)
            return False

        gh_token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
        if gh_token:
            run_cmd(
                [
                    "git",
                    "remote",
                    "set-url",
                    "origin",
                    f"https://x-access-token:{gh_token}@github.com/{repo_full_name}.git",
                ],
                cwd=clone_path,
            )

        branch_name = SYNC_BRANCH
        existing_tree = ""
        existing_sha = ""
        if primary_pr:
            branch_name = str(primary_pr["headRefName"])
            f_code, _, _ = run_cmd(
                ["git", "fetch", "origin", branch_name, "--depth=1"], cwd=clone_path
            )
            if f_code == 0:
                _, existing_sha, _ = run_cmd(
                    ["git", "rev-parse", "FETCH_HEAD"], cwd=clone_path
                )
                existing_sha = existing_sha.strip()
                _, existing_tree, _ = run_cmd(
                    ["git", "rev-parse", "FETCH_HEAD^{tree}"], cwd=clone_path
                )
                existing_tree = existing_tree.strip()

        run_cmd(["git", "checkout", "-B", branch_name], cwd=clone_path)

        changes = apply_sync_to_clone(
            clone_path,
            repo_full_name,
            sync_tool_version=sync_tool_version,
            repo_meta=repo_meta,
        )
        _, status_out, _ = run_cmd(["git", "status", "--porcelain"], cwd=clone_path)
        if not status_out.strip():
            log.info("No changes needed for %s (already aligned).", repo_full_name)
            if primary_pr and apply:
                pr_num = str(primary_pr["number"])
                run_cmd(
                    [
                        "gh",
                        "pr",
                        "close",
                        pr_num,
                        "--repo",
                        repo_full_name,
                        "--comment",
                        "Closed automatically: repository is already aligned with `FaserF/repo-template`.",
                    ],
                    cwd=clone_path,
                )
            return True

        pr_title, pr_body = build_dynamic_pr_summary(changes)
        if not apply:
            log.info(
                "[DRY-RUN] %s (%s) -> %s\n%s",
                repo_full_name,
                branch_name,
                pr_title,
                status_out,
            )
            return True

        run_cmd(["git", "config", "user.name", BOT_NAME], cwd=clone_path)
        run_cmd(["git", "config", "user.email", BOT_EMAIL], cwd=clone_path)
        run_cmd(["git", "add", "."], cwd=clone_path)
        run_cmd(["git", "commit", "-m", f"{pr_title}\n\n{pr_body}"], cwd=clone_path)

        _, new_tree, _ = run_cmd(["git", "rev-parse", "HEAD^{tree}"], cwd=clone_path)
        new_tree = new_tree.strip()

        if primary_pr and existing_tree and new_tree == existing_tree:
            pr_num = str(primary_pr["number"])
            log.info(
                "PR #%s on %s already matches target tree; skipping duplicate push.",
                pr_num,
                repo_full_name,
            )
        else:
            if not primary_pr:
                # Remove orphaned closed/merged sync branch so fresh branch pushes cleanly.
                ls_code, ls_out, _ = run_cmd(
                    ["git", "ls-remote", "--heads", "origin", branch_name],
                    cwd=clone_path,
                )
                if ls_code == 0 and ls_out.strip():
                    log.info(
                        "Removing orphaned remote branch '%s' on %s (no open PR).",
                        branch_name,
                        repo_full_name,
                    )
                    run_cmd(
                        ["git", "push", "origin", "--delete", branch_name],
                        cwd=clone_path,
                    )
            if primary_pr and existing_sha:
                push_cmd = [
                    "git",
                    "push",
                    f"--force-with-lease=refs/heads/{branch_name}:{existing_sha}",
                    "-u",
                    "origin",
                    branch_name,
                ]
            elif primary_pr:
                push_cmd = [
                    "git",
                    "push",
                    "--force-with-lease",
                    "-u",
                    "origin",
                    branch_name,
                ]
            else:
                push_cmd = ["git", "push", "-u", "origin", branch_name]
            code, _, push_err = run_cmd(push_cmd, cwd=clone_path)
            if code != 0:
                log.error("Failed to push branch to %s: %s", repo_full_name, push_err)
                return False

        if primary_pr:
            pr_num = str(primary_pr["number"])
            for dup in open_prs[1:]:
                run_cmd(
                    [
                        "gh",
                        "pr",
                        "close",
                        str(dup["number"]),
                        "--repo",
                        repo_full_name,
                        "--comment",
                        f"Superseded by #{pr_num}.",
                    ],
                    cwd=clone_path,
                )
            existing_title = str(primary_pr.get("title") or "").strip()
            existing_body = str(primary_pr.get("body") or "").strip()
            if "<!-- auto-merge-check -->- [x]" in existing_body.lower():
                run_cmd(
                    [
                        "gh",
                        "pr",
                        "merge",
                        pr_num,
                        "--repo",
                        repo_full_name,
                        "--squash",
                        "--auto",
                    ],
                    cwd=clone_path,
                )
            if "<!-- close-ignore-check -->- [x]" in existing_body.lower():
                run_cmd(
                    [
                        "gh",
                        "pr",
                        "close",
                        pr_num,
                        "--repo",
                        repo_full_name,
                        "--comment",
                        "Closed as requested via checkbox.",
                    ],
                    cwd=clone_path,
                )
                return True
            if existing_title == pr_title.strip() and existing_body == pr_body.strip():
                log.info(
                    "PR #%s on %s title/body already up to date; skipping edit.",
                    pr_num,
                    repo_full_name,
                )
                return True
            run_cmd(
                [
                    "gh",
                    "pr",
                    "edit",
                    pr_num,
                    "--repo",
                    repo_full_name,
                    "--title",
                    pr_title,
                    "--body",
                    pr_body,
                ],
                cwd=clone_path,
            )
            log.info(
                "Updated existing open PR #%s for %s in-place.",
                pr_num,
                repo_full_name,
            )
            return True

        code, pr_out, pr_err = run_cmd(
            [
                "gh",
                "pr",
                "create",
                "--repo",
                repo_full_name,
                "--head",
                branch_name,
                "--title",
                pr_title,
                "--body",
                pr_body,
            ],
            cwd=clone_path,
        )
        if code == 0:
            log.info("Successfully created PR for %s: %s", repo_full_name, pr_out)
            return True
        if "already exists" in pr_err.lower():
            run_cmd(
                [
                    "gh",
                    "pr",
                    "edit",
                    branch_name,
                    "--repo",
                    repo_full_name,
                    "--title",
                    pr_title,
                    "--body",
                    pr_body,
                ],
                cwd=clone_path,
            )
            log.info("Updated existing PR for %s with dynamic summary.", repo_full_name)
            return True

        log.warning("PR creation had error on %s: %s", repo_full_name, pr_err)
        return False

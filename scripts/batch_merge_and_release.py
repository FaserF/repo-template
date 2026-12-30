#!/usr/bin/env python3
"""Wave-throttled batch squash-merge and GitHub Release runner.

Eliminates GitHub runner queue saturation during multi-repo rollouts by
merging green PRs directly (no --auto failures) and triggering official
GitHub Releases in bounded waves of 5-8 repos.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import logging
import subprocess
import time
from pathlib import Path
from typing import Any

__version__ = "12.6.10"


def _gh(args: list[str], timeout: int = 60) -> tuple[int, str, str]:
    res = subprocess.run(
        ["gh", *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout,
        check=False,
    )
    return res.returncode, res.stdout.strip(), res.stderr.strip()


def _parse_semver(tag: str) -> tuple[int, int, int] | None:
    core = tag.lstrip("vV").split("-", 1)[0]
    parts = core.split(".")
    if len(parts) == 3 and all(p.isdigit() for p in parts):
        return int(parts[0]), int(parts[1]), int(parts[2])
    return None


def next_tag(repo: str, bump: str = "patch") -> str:
    """Compute next SemVer tag from latest GitHub release or git tag."""
    rc, out, _ = _gh(["release", "view", "--repo", repo, "--json", "tagName"])
    latest = ""
    if rc == 0 and out:
        try:
            latest = str(json.loads(out).get("tagName") or "")
        except json.JSONDecodeError:
            latest = ""
    if not latest:
        rc2, out2, _ = _gh(["api", f"repos/{repo}/tags", "--jq", ".[0].name"])
        if rc2 == 0 and out2:
            latest = out2.splitlines()[0].strip()
    parsed = _parse_semver(latest)
    if not parsed:
        return "v0.1.0"
    major, minor, patch = parsed
    prefix = "v" if (not latest or latest.startswith(("v", "V"))) else ""
    if bump == "minor":
        return f"{prefix}{major}.{minor + 1}.0"
    return f"{prefix}{major}.{minor}.{patch + 1}"


def try_merge_pr(spec: str, dry_run: bool = False) -> dict[str, Any]:
    """Squash-merge a single owner/repo#num PR if checks are green."""
    repo, num = spec.split("#", 1)
    rc, out, err = _gh(
        [
            "pr",
            "view",
            num,
            "--repo",
            repo,
            "--json",
            "state,mergeStateStatus,statusCheckRollup",
        ]
    )
    if rc != 0:
        return {"spec": spec, "status": "error", "detail": err[:200]}
    data = json.loads(out)
    if data.get("state") == "MERGED":
        return {"spec": spec, "status": "already_merged"}
    if data.get("state") != "OPEN":
        return {
            "spec": spec,
            "status": f"skipped_{data.get('state', 'unknown').lower()}",
        }
    checks = data.get("statusCheckRollup") or []
    pending = [c.get("name") for c in checks if c.get("status") != "COMPLETED"]
    failed = [
        c.get("name")
        for c in checks
        if c.get("status") == "COMPLETED"
        and c.get("conclusion")
        in ("FAILURE", "CANCELLED", "TIMED_OUT", "ACTION_REQUIRED")
    ]
    if failed:
        return {"spec": spec, "status": "failed_checks", "checks": failed}
    if pending:
        return {"spec": spec, "status": "pending_checks", "checks": pending}
    if dry_run:
        return {"spec": spec, "status": "dry_run_merge"}
    mrc, _mout, merr = _gh(
        ["pr", "merge", num, "--repo", repo, "--squash", "--delete-branch"]
    )
    if mrc != 0:
        return {"spec": spec, "status": "merge_error", "detail": merr[:200]}
    return {"spec": spec, "status": "merged"}


def trigger_release(repo: str, bump: str, dry_run: bool = False) -> dict[str, Any]:
    """Create next official GitHub Release with generated notes."""
    tag = next_tag(repo, bump=bump)
    if dry_run:
        return {"repo": repo, "tag": tag, "status": "dry_run_release"}
    rc, out, err = _gh(
        ["release", "create", tag, "--repo", repo, "--title", tag, "--generate-notes"]
    )
    if rc != 0:
        return {"repo": repo, "tag": tag, "status": "error", "detail": err[:200]}
    return {"repo": repo, "tag": tag, "status": "created", "url": out}


def wait_latest_release_run(repo: str, timeout_s: int = 300) -> str:
    """Poll latest release workflow run briefly with bounded timeout."""
    deadline = time.monotonic() + timeout_s
    while time.monotonic() < deadline:
        rc, out, _ = _gh(
            [
                "run",
                "list",
                "--repo",
                repo,
                "--event",
                "release",
                "--limit",
                "1",
                "--json",
                "status,conclusion,url",
            ]
        )
        if rc == 0 and out:
            try:
                runs = json.loads(out)
                if runs:
                    st = runs[0].get("status")
                    conc = runs[0].get("conclusion")
                    if st == "completed":
                        return str(conc or "unknown")
            except json.JSONDecodeError as err:
                logging.getLogger(__name__).debug("Invalid gh run JSON: %s", err)
        time.sleep(15)
    return "timeout"


def _load_specs(args: argparse.Namespace) -> tuple[list[str], list[str]]:
    prs: list[str] = list(args.prs or [])
    repos: list[str] = list(args.repos or [])
    if args.prs_file:
        for line in Path(args.prs_file).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "#" in line:
                prs.append(line)
    if args.repos_file:
        for line in Path(args.repos_file).read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#"):
                repos.append(line)
    return prs, repos


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Wave-throttled batch merge & release."
    )
    parser.add_argument("--prs", nargs="*", help="PR specs like owner/repo#123")
    parser.add_argument("--prs-file", default="")
    parser.add_argument("--repos", nargs="*", help="Repos to release like owner/repo")
    parser.add_argument("--repos-file", default="")
    parser.add_argument("--wave-size", type=int, default=6)
    parser.add_argument("--bump", choices=["patch", "minor"], default="patch")
    parser.add_argument("--wait-release", action="store_true")
    parser.add_argument("--release-timeout", type=int, default=240)
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--output-json", default="")
    args = parser.parse_args(argv)

    prs, repos = _load_specs(args)
    wave_size = max(1, min(args.wave_size, 10))
    summary: dict[str, Any] = {"merges": [], "releases": []}

    for i in range(0, len(prs), wave_size):
        wave = prs[i : i + wave_size]
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(wave)) as pool:
            futs = [pool.submit(try_merge_pr, spec, args.dry_run) for spec in wave]
            summary["merges"].extend(f.result() for f in futs)

    for i in range(0, len(repos), wave_size):
        wave = repos[i : i + wave_size]
        with concurrent.futures.ThreadPoolExecutor(max_workers=len(wave)) as pool:
            futs = [
                pool.submit(trigger_release, r, args.bump, args.dry_run) for r in wave
            ]
            wave_res = [f.result() for f in futs]
        if args.wait_release and not args.dry_run:
            with concurrent.futures.ThreadPoolExecutor(
                max_workers=len(wave_res)
            ) as pool:
                wait_futs = {
                    pool.submit(
                        wait_latest_release_run, item["repo"], args.release_timeout
                    ): item
                    for item in wave_res
                    if item["status"] == "created"
                }
                for fut, item in wait_futs.items():
                    item["workflow_conclusion"] = fut.result()
        summary["releases"].extend(wave_res)

    text = json.dumps(summary, indent=2)
    if args.output_json:
        Path(args.output_json).write_text(text + "\n", encoding="utf-8")
    print(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Batch CI & release watcher for multiple GitHub PRs / repos (zero LLM polling).

Usage:
  watch_fleet_ci.py --prs FaserF/ha-sentinel#12 FaserF/AegisBot#34
  watch_fleet_ci.py --runs FaserF/repo-template:51638292031
"""

from __future__ import annotations

import argparse
import concurrent.futures
import json
import subprocess
import sys
import time

__version__ = "12.6.10"


def _gh_json(args: list[str], timeout: int = 30) -> object:
    proc = subprocess.run(
        ["gh", *args], text=True, capture_output=True, timeout=timeout, check=False
    )
    if proc.returncode != 0:
        raise RuntimeError(proc.stderr.strip()[:240] or f"gh failed: {args}")
    return json.loads(proc.stdout) if proc.stdout.strip() else {}


def _check_pr(spec: str, auto_merge: bool) -> dict[str, object]:
    repo, num = spec.split("#", 1)
    data = _gh_json(
        [
            "pr",
            "view",
            num,
            "-R",
            repo,
            "--json",
            "state,mergeStateStatus,statusCheckRollup,url",
        ]
    )
    assert isinstance(data, dict)
    state = str(data.get("state", "UNKNOWN"))
    if state in {"MERGED", "CLOSED"}:
        return {"spec": spec, "state": state, "url": data.get("url", ""), "done": True}

    checks = data.get("statusCheckRollup") or []
    pending: list[str] = []
    failed: list[str] = []
    for chk in checks:
        name = str(chk.get("name") or chk.get("context") or "check")
        status = str(chk.get("status") or "").upper()
        concl = str(chk.get("conclusion") or "").upper()
        if status and status != "COMPLETED":
            pending.append(name)
        elif concl in {
            "FAILURE",
            "TIMED_OUT",
            "STARTUP_FAILURE",
            "CANCELLED",
            "ACTION_REQUIRED",
        }:
            # Ignore known optional PR target failures that do not block merge.
            if name in {"PR Reviewer", "Labeler"} and concl == "STARTUP_FAILURE":
                continue
            failed.append(f"{name}:{concl}")

    if failed and not pending:
        return {
            "spec": spec,
            "state": "FAILED",
            "failed": failed,
            "url": data.get("url", ""),
            "done": True,
        }
    if not pending and not failed and auto_merge:
        subprocess.run(
            ["gh", "pr", "merge", num, "-R", repo, "--squash"],
            text=True,
            capture_output=True,
            timeout=30,
            check=False,
        )
        return {
            "spec": spec,
            "state": "MERGE_TRIGGERED",
            "url": data.get("url", ""),
            "done": False,
        }
    return {"spec": spec, "state": "PENDING", "pending": pending[:8], "done": False}


def _check_run(spec: str) -> dict[str, object]:
    repo, run_id = spec.split(":", 1)
    data = _gh_json(
        [
            "run",
            "view",
            run_id,
            "-R",
            repo,
            "--json",
            "status,conclusion,url,displayTitle",
        ]
    )
    assert isinstance(data, dict)
    status = str(data.get("status", "")).upper()
    concl = str(data.get("conclusion", "")).upper()
    if status != "COMPLETED":
        return {
            "spec": spec,
            "state": "PENDING",
            "title": data.get("displayTitle", ""),
            "done": False,
        }
    if concl in {"SUCCESS", "SKIPPED", "NEUTRAL"}:
        return {"spec": spec, "state": concl, "url": data.get("url", ""), "done": True}
    log_proc = subprocess.run(
        ["gh", "run", "view", run_id, "-R", repo, "--log-failed"],
        text=True,
        capture_output=True,
        timeout=45,
        check=False,
    )
    tail = "\n".join((log_proc.stdout or log_proc.stderr).splitlines()[-30:])
    return {
        "spec": spec,
        "state": concl or "FAILED",
        "url": data.get("url", ""),
        "log_tail": tail,
        "done": True,
    }


def main() -> int:
    parser = argparse.ArgumentParser(description="Batch GitHub PR and workflow watcher")
    parser.add_argument("--prs", nargs="*", default=[], help="List of owner/repo#num")
    parser.add_argument(
        "--runs", nargs="*", default=[], help="List of owner/repo:run_id"
    )
    parser.add_argument("--interval", type=int, default=20)
    parser.add_argument("--timeout", type=int, default=600)
    parser.add_argument("--auto-merge", action="store_true")
    parser.add_argument("--workers", type=int, default=8)
    args = parser.parse_args()

    deadline = time.monotonic() + args.timeout
    latest: dict[str, dict[str, object]] = {}
    pending_prs = list(args.prs)
    pending_runs = list(args.runs)

    while pending_prs or pending_runs:
        next_prs: list[str] = []
        next_runs: list[str] = []
        with concurrent.futures.ThreadPoolExecutor(
            max_workers=max(1, args.workers)
        ) as pool:
            pr_futs = {
                pool.submit(_check_pr, p, args.auto_merge): p for p in pending_prs
            }
            run_futs = {pool.submit(_check_run, r): r for r in pending_runs}
            for fut, spec in pr_futs.items():
                try:
                    res = fut.result()
                except (
                    RuntimeError,
                    subprocess.SubprocessError,
                    OSError,
                    ValueError,
                ) as exc:
                    res = {
                        "spec": spec,
                        "state": "ERROR",
                        "reason": str(exc)[:200],
                        "done": True,
                    }
                latest[spec] = res
                if not res.get("done"):
                    next_prs.append(spec)
            for fut, spec in run_futs.items():
                try:
                    res = fut.result()
                except (
                    RuntimeError,
                    subprocess.SubprocessError,
                    OSError,
                    ValueError,
                ) as exc:
                    res = {
                        "spec": spec,
                        "state": "ERROR",
                        "reason": str(exc)[:200],
                        "done": True,
                    }
                latest[spec] = res
                if not res.get("done"):
                    next_runs.append(spec)

        pending_prs, pending_runs = next_prs, next_runs
        if not (pending_prs or pending_runs):
            break
        if time.monotonic() >= deadline:
            break
        time.sleep(max(5, args.interval))

    results = [latest[k] for k in sorted(latest)]
    failed = [
        r
        for r in results
        if r.get("state") in {"FAILED", "FAILURE", "TIMED_OUT", "ERROR", "CANCELLED"}
    ]
    pending = [r for r in results if not r.get("done")]
    print(
        json.dumps(
            {"failed": len(failed), "pending": len(pending), "results": results},
            indent=2,
        )
    )
    return 1 if (failed or pending) else 0


if __name__ == "__main__":
    sys.exit(main())

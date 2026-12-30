#!/usr/bin/env python3
"""Verify Preflight-Gate tree-SHA12 trailer on HEAD for CI fast-skip parity."""

from __future__ import annotations

import argparse
import os
import subprocess
from pathlib import Path

__version__ = "12.6.10"

DEFAULT_TRUSTED_ACTORS = frozenset(
    {"faserf", "faserf-hermes-agent[bot]", "github-actions[bot]"}
)


def _git(repo_root: Path, *args: str) -> str:
    res = subprocess.run(
        ["git", *args],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    return res.stdout.strip() if res.returncode == 0 else ""


def verify_trailer(
    repo_root: Path,
    *,
    actor: str = "",
    is_fork_pr: bool = False,
    trusted_actors: frozenset[str] = DEFAULT_TRUSTED_ACTORS,
) -> tuple[bool, str]:
    """Return (verified, reason) for HEAD commit's Preflight-Gate trailer."""
    if is_fork_pr:
        return False, "fork-pr"
    if actor and actor.lower() not in trusted_actors:
        return False, f"untrusted-actor:{actor}"
    tree_sha = _git(repo_root, "rev-parse", "HEAD^{tree}")
    if len(tree_sha) < 12:
        return False, "no-tree-sha"
    tree12 = tree_sha[:12]
    body = _git(repo_root, "log", "-1", "--format=%B", "HEAD")
    expected = f"Preflight-Gate: pass ({tree12})"
    for line in body.splitlines():
        if line.strip() == expected:
            return True, f"matched:{tree12}"
    return False, f"missing-or-stale:{tree12}"


def _write_github_output(verified: bool, reason: str) -> None:
    out_path = os.environ.get("GITHUB_OUTPUT")
    if not out_path:
        return
    with Path(out_path).open("a", encoding="utf-8") as fh:
        fh.write(f"verified={'true' if verified else 'false'}\n")
        fh.write(f"reason={reason}\n")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo-root", default=".")
    parser.add_argument("--actor", default=os.environ.get("GITHUB_ACTOR", ""))
    parser.add_argument("--is-fork-pr", action="store_true")
    parser.add_argument(
        "--trusted-actors", default="", help="Comma-separated trusted GitHub actors."
    )
    args = parser.parse_args(argv)

    trusted = (
        frozenset(
            a.strip().lower() for a in args.trusted_actors.split(",") if a.strip()
        )
        if args.trusted_actors
        else DEFAULT_TRUSTED_ACTORS
    )
    verified, reason = verify_trailer(
        Path(args.repo_root).resolve(),
        actor=args.actor,
        is_fork_pr=args.is_fork_pr,
        trusted_actors=trusted,
    )
    _write_github_output(verified, reason)
    print(f"preflight_verified={'true' if verified else 'false'} reason={reason}")
    if verified:
        print(
            f"::notice::Preflight-Gate verified ({reason}); skipping duplicated static lint checks."
        )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
"""Shared git ref, pre-push stdin, and tree-SHA stamp helpers for gate scripts."""

from __future__ import annotations

import fnmatch
import subprocess
from dataclasses import dataclass
from pathlib import Path

__version__ = "12.6.10"

ZERO_SHA = "0" * 40
STAMP_FILENAME = "faserf-preflight-tree"
TRAILER_KEY = "Preflight-Gate"

DEFAULT_SKIP_PATHS: tuple[str, ...] = (
    "*.md",
    "docs/**",
    "tests/**",
    "translations/**",
    "strings.json",
    "*.lock",
    "package-lock.json",
    "pnpm-lock.yaml",
    "yarn.lock",
    "CHANGELOG.md",
    "AGENTS.md",
)


@dataclass(frozen=True)
class PushRef:
    local_ref: str
    local_sha: str
    remote_ref: str
    remote_sha: str

    @property
    def is_delete(self) -> bool:
        return self.local_sha == ZERO_SHA or not self.local_sha

    @property
    def is_new(self) -> bool:
        return self.remote_sha == ZERO_SHA or not self.remote_sha

    @property
    def is_version_tag(self) -> bool:
        return self.remote_ref.startswith("refs/tags/v") or self.local_ref.startswith(
            "refs/tags/v"
        )


def git_dir(repo_root: Path) -> Path:
    """Resolve the effective git directory (handles linked worktrees)."""
    res = subprocess.run(
        ["git", "rev-parse", "--git-dir"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        check=False,
    )
    if res.returncode == 0 and res.stdout.strip():
        gd = Path(res.stdout.strip())
        return gd if gd.is_absolute() else (repo_root / gd).resolve()
    return repo_root / ".git"


def current_tree_sha12(repo_root: Path, *, staged: bool = False) -> str | None:
    """Return first 12 hex chars of staged index tree or HEAD^{tree}."""
    cmd = ["git", "write-tree"] if staged else ["git", "rev-parse", "HEAD^{tree}"]
    res = subprocess.run(
        cmd, cwd=repo_root, capture_output=True, text=True, check=False
    )
    if res.returncode == 0:
        sha = res.stdout.strip()
        if len(sha) >= 12:
            return sha[:12]
    return None


def write_preflight_stamp(repo_root: Path) -> str | None:
    """Write current staged tree SHA12 to .git/faserf-preflight-tree."""
    tree12 = current_tree_sha12(repo_root, staged=True)
    if not tree12:
        return None
    stamp_path = git_dir(repo_root) / STAMP_FILENAME
    stamp_path.write_text(tree12 + "\n", encoding="utf-8")
    return tree12


def head_has_verified_trailer(repo_root: Path) -> bool:
    """Return True when HEAD commit carries a matching Preflight-Gate tree SHA12 trailer."""
    tree12 = current_tree_sha12(repo_root, staged=False)
    if not tree12:
        return False
    res = subprocess.run(
        ["git", "log", "-1", "--format=%B", "HEAD"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if res.returncode != 0:
        return False
    expected = f"{TRAILER_KEY}: pass ({tree12})"
    return any(line.strip() == expected for line in res.stdout.splitlines())


def parse_prepush_stdin(raw: str) -> list[PushRef]:
    """Parse git pre-push hook stdin lines: <local_ref> <local_sha> <remote_ref> <remote_sha>."""
    refs: list[PushRef] = []
    for line in raw.splitlines():
        parts = line.strip().split()
        if len(parts) == 4:
            refs.append(PushRef(*parts))
    return refs


def detect_base_branch(repo_root: Path) -> str:
    """Detect best available base branch ref."""
    for cand in ("origin/main", "origin/master", "main", "master"):
        res = subprocess.run(
            ["git", "rev-parse", "--verify", cand],
            cwd=repo_root,
            capture_output=True,
            text=True,
            check=False,
        )
        if res.returncode == 0:
            return cand
    return "HEAD~1"


def _diff_name_only(repo_root: Path, *args: str) -> list[str]:
    res = subprocess.run(
        ["git", "diff", "--name-only", "--diff-filter=ACMR", *args],
        cwd=repo_root,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        check=False,
    )
    if res.returncode != 0:
        return []
    return [line.strip() for line in res.stdout.splitlines() if line.strip()]


def changed_files_for_push(
    repo_root: Path,
    push_refs: list[PushRef] | None = None,
    base: str | None = None,
    *,
    staged_only: bool = False,
) -> tuple[list[str], str | None, bool, bool]:
    """Compute changed existing files for staged, pre-push ref list, or working diff.

    Returns (files, diff_base_ref, all_deletes, has_version_tag).
    """
    if staged_only:
        files = [
            f
            for f in _diff_name_only(repo_root, "--cached")
            if (repo_root / f).is_file()
        ]
        return sorted(set(files)), None, False, False

    if push_refs is not None and len(push_refs) > 0:
        has_vtag = any(r.is_version_tag and not r.is_delete for r in push_refs)
        live_refs = [r for r in push_refs if not r.is_delete]
        if not live_refs:
            return [], None, True, False
        files_set: set[str] = set()
        primary_base: str | None = None
        default_base = base or detect_base_branch(repo_root)
        for ref in live_refs:
            if not ref.is_new:
                rng = f"{ref.remote_sha}..{ref.local_sha}"
                primary_base = primary_base or ref.remote_sha
                files_set.update(_diff_name_only(repo_root, rng))
            else:
                mb = subprocess.run(
                    ["git", "merge-base", default_base, ref.local_sha],
                    cwd=repo_root,
                    capture_output=True,
                    text=True,
                    check=False,
                )
                mb_sha = mb.stdout.strip() if mb.returncode == 0 else ""
                if mb_sha and mb_sha != ref.local_sha:
                    primary_base = primary_base or mb_sha
                    files_set.update(
                        _diff_name_only(repo_root, f"{mb_sha}..{ref.local_sha}")
                    )
                else:
                    res = subprocess.run(
                        [
                            "git",
                            "diff-tree",
                            "--no-commit-id",
                            "--name-only",
                            "-r",
                            "--diff-filter=ACMR",
                            ref.local_sha,
                        ],
                        cwd=repo_root,
                        capture_output=True,
                        text=True,
                        check=False,
                    )
                    if res.returncode == 0:
                        files_set.update(
                            ln.strip() for ln in res.stdout.splitlines() if ln.strip()
                        )
        existing = sorted(f for f in files_set if (repo_root / f).is_file())
        return existing, primary_base, False, has_vtag

    ref = base or detect_base_branch(repo_root)
    files_set = set(_diff_name_only(repo_root, f"{ref}...HEAD"))
    files_set.update(_diff_name_only(repo_root, "HEAD"))
    untracked = subprocess.run(
        ["git", "ls-files", "--others", "--exclude-standard"],
        cwd=repo_root,
        capture_output=True,
        text=True,
        check=False,
    )
    if untracked.returncode == 0:
        files_set.update(
            ln.strip() for ln in untracked.stdout.splitlines() if ln.strip()
        )
    return sorted(f for f in files_set if (repo_root / f).is_file()), ref, False, False


def all_paths_match(
    paths: list[str], patterns: list[str] | tuple[str, ...] | None = None
) -> bool:
    """Return True when paths is non-empty and every path matches at least one glob pattern."""
    if not paths:
        return False
    pats = patterns or DEFAULT_SKIP_PATHS
    for path in paths:
        norm = path.replace("\\", "/")
        if not any(
            fnmatch.fnmatch(norm, pat)
            or (pat.endswith("/**") and norm.startswith(pat[:-2]))
            for pat in pats
        ):
            return False
    return True

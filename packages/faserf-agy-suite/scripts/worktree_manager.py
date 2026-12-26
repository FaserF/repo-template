"""Isolated git worktree lifecycle manager with safe diff, apply & nested-repo/submodule guards."""

from __future__ import annotations

import re
import shutil
import subprocess
from pathlib import Path
from typing import Any

from workspace_state import WORKSPACE_DIR, assert_contained, resolve_repo_root

WORKTREES_DIR = "worktrees"
_WORKER_ID_RE = re.compile(r"^[a-z0-9][a-z0-9_-]{0,47}$")


def _git(args: list[str], cwd: Path, timeout_s: int = 20) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        ["git", *args],
        cwd=str(cwd),
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
        timeout=timeout_s,
        check=False,
    )


def _worktrees_root(repo: Path, dir_name: str = WORKSPACE_DIR) -> Path:
    ws = assert_contained(repo, dir_name, kind="dir")
    ws.mkdir(mode=0o700, exist_ok=True)
    gi = assert_contained(ws, ".gitignore", kind="file")
    if not gi.exists():
        gi.write_text("*\n", encoding="utf-8")
    wt = assert_contained(ws, WORKTREES_DIR, kind="dir")
    wt.mkdir(mode=0o700, exist_ok=True)
    return wt


def create_worktree(
    cwd: str | Path,
    worker_id: str,
    *,
    base_ref: str = "HEAD",
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Create a detached isolated git worktree for a worker under .faserf-swarm/worktrees/<id>."""
    wid = worker_id.strip().lower()
    if not _WORKER_ID_RE.match(wid):
        raise ValueError(f"Invalid worker_id: {worker_id!r}")
    repo = resolve_repo_root(cwd)
    wt_root = _worktrees_root(repo, dir_name)
    wt_path = assert_contained(wt_root, wid, kind="dir")
    if wt_path.exists():
        return {"ok": True, "worker_id": wid, "path": str(wt_path), "reused": True}
    res = _git(["worktree", "add", "--detach", str(wt_path), base_ref], repo)
    if res.returncode != 0:
        return {"ok": False, "worker_id": wid, "error": res.stderr.strip() or res.stdout.strip()}
    head = _git(["rev-parse", "HEAD"], wt_path).stdout.strip()
    return {"ok": True, "worker_id": wid, "path": str(wt_path), "head": head, "reused": False}


def list_worktrees(cwd: str | Path = ".", *, dir_name: str = WORKSPACE_DIR) -> list[dict[str, Any]]:
    """List managed worktrees under .faserf-swarm/worktrees/."""
    repo = resolve_repo_root(cwd)
    wt_root = repo / dir_name / WORKTREES_DIR
    if not wt_root.is_dir() or wt_root.is_symlink():
        return []
    out: list[dict[str, Any]] = []
    for entry in sorted(wt_root.iterdir()):
        if not entry.is_dir() or entry.is_symlink():
            continue
        st = _git(["status", "--porcelain"], entry)
        changed = [line for line in st.stdout.splitlines() if line.strip()]
        out.append({"worker_id": entry.name, "path": str(entry), "dirty_count": len(changed)})
    return out


def _detect_special_paths(wt_path: Path) -> tuple[list[str], list[str]]:
    submodules: list[str] = []
    nested_repos: list[str] = []
    sm = _git(["submodule", "status"], wt_path)
    if sm.returncode == 0:
        for line in sm.stdout.splitlines():
            parts = line.strip().split()
            if len(parts) >= 2 and line[:1] in ("+", "-", "U"):
                submodules.append(parts[1])
    for child in wt_path.rglob(".git"):
        if child.parent == wt_path:
            continue
        rel = str(child.parent.relative_to(wt_path)).replace("\\", "/")
        if rel not in submodules:
            nested_repos.append(rel)
            if len(nested_repos) >= 16:
                break
    return sorted(set(submodules)), sorted(set(nested_repos))


def diff_worktree(
    cwd: str | Path,
    worker_id: str,
    *,
    max_bytes: int = 262_144,
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Return unified diff + untracked files + submodule/nested-repo warnings for a worktree."""
    repo = resolve_repo_root(cwd)
    wt_path = assert_contained(_worktrees_root(repo, dir_name), worker_id.strip().lower(), kind="dir")
    if not wt_path.is_dir():
        return {"ok": False, "error": f"Worktree not found: {worker_id}"}
    diff_res = _git(["diff", "HEAD"], wt_path)
    untracked_res = _git(["ls-files", "--others", "--exclude-standard"], wt_path)
    untracked = [u.strip() for u in untracked_res.stdout.splitlines() if u.strip()]
    submodules, nested_repos = _detect_special_paths(wt_path)
    diff_text = diff_res.stdout
    truncated = len(diff_text.encode("utf-8")) > max_bytes
    if truncated:
        diff_text = diff_text[:max_bytes] + "\n... [truncated]"
    return {
        "ok": True,
        "worker_id": worker_id.strip().lower(),
        "path": str(wt_path),
        "diff": diff_text,
        "truncated": truncated,
        "untracked": untracked,
        "submodules_not_applied": submodules,
        "nested_repos": nested_repos,
    }


def apply_worktree_diff(
    cwd: str | Path,
    worker_id: str,
    *,
    dry_run: bool = False,
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Apply tracked diff and copy non-nested untracked files from worktree into main checkout."""
    repo = resolve_repo_root(cwd)
    info = diff_worktree(repo, worker_id, max_bytes=8_388_608, dir_name=dir_name)
    if not info.get("ok"):
        return info
    wt_path = Path(info["path"])
    patch = info["diff"]
    applied_untracked: list[str] = []
    nested_set = set(info["nested_repos"])
    if patch.strip():
        cmd = ["apply", "--check"] if dry_run else ["apply", "--3way"]
        proc = subprocess.run(
            ["git", *cmd, "-"],
            input=patch,
            cwd=str(repo),
            capture_output=True,
            text=True,
            encoding="utf-8",
            timeout=20,
            check=False,
        )
        if proc.returncode != 0:
            return {"ok": False, "error": proc.stderr.strip() or proc.stdout.strip(), "dry_run": dry_run}
    for rel in info["untracked"]:
        if any(rel == nr or rel.startswith(f"{nr}/") for nr in nested_set):
            continue
        src = wt_path / rel
        dst = repo / rel
        if src.is_file() and not src.is_symlink():
            if not dry_run:
                dst.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(src, dst)
            applied_untracked.append(rel)
    return {
        "ok": True,
        "dry_run": dry_run,
        "patch_bytes": len(patch.encode("utf-8")),
        "applied_untracked": applied_untracked,
        "submodules_not_applied": info["submodules_not_applied"],
        "nested_repos": info["nested_repos"],
    }


def remove_worktree(
    cwd: str | Path,
    worker_id: str,
    *,
    force: bool = False,
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Remove a managed worktree cleanly and report any residual filesystem lock error."""
    repo = resolve_repo_root(cwd)
    wid = worker_id.strip().lower()
    wt_path = assert_contained(_worktrees_root(repo, dir_name), wid, kind="dir")
    if not wt_path.exists():
        _git(["worktree", "prune"], repo)
        return {"ok": True, "worker_id": wid, "removed": False, "worktree_error": None}
    args = ["worktree", "remove"]
    if force:
        args.append("--force")
    args.append(str(wt_path))
    res = _git(args, repo)
    if res.returncode != 0:
        return {"ok": False, "worker_id": wid, "removed": False, "worktree_error": res.stderr.strip() or res.stdout.strip()}
    _git(["worktree", "prune"], repo)
    return {"ok": True, "worker_id": wid, "removed": True, "worktree_error": None}

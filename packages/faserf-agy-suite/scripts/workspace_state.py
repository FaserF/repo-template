"""Ephemeral .faserf-swarm/ workspace state: atomic prepare, status, archive & containment."""

from __future__ import annotations

import json
import logging
import os
import re
import shutil
import subprocess
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

WORKSPACE_DIR = ".faserf-swarm"
ACTIVE_DIR = "active"
ARCHIVE_DIR = "archive"
BRIEFS_DIR = "briefs"
MANIFEST_FILE = "manifest.json"
SELF_IGNORE = "*\n"

VALID_ARCHETYPES = frozenset({"bootstrap", "build", "investigate"})
VALID_MODES = frozenset({"solo", "swarm", "fswarm", "boost", "teamwork"})
VALID_STATUSES = frozenset({"prepared", "in_progress", "archived"})
_SAFE_ID_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$")


def _utc_now() -> str:
    return datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def _utc_stamp() -> str:
    return datetime.now(UTC).strftime("%Y%m%dT%H%M%SZ")


def resolve_repo_root(cwd: str | Path | None = None) -> Path:
    """Resolve git toplevel when inside a git repo, otherwise resolved cwd."""
    start = Path(cwd or Path.cwd()).resolve()
    if start.is_file():
        start = start.parent
    try:
        res = subprocess.run(
            ["git", "rev-parse", "--show-toplevel"],
            cwd=str(start),
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        if res.returncode == 0 and res.stdout.strip():
            return Path(res.stdout.strip()).resolve()
    except (OSError, subprocess.SubprocessError) as exc:
        logging.getLogger(__name__).debug("git rev-parse --show-toplevel skipped: %s", exc)
    return start


def assert_contained(parent: Path, name: str, *, kind: str = "dir") -> Path:
    """Verify `parent/name` is not a symlink and resolves strictly inside `parent`."""
    if not name or "/" in name or "\\" in name or name in (".", ".."):
        raise ValueError(f"Invalid path segment: {name!r}")
    target = parent / name
    if target.is_symlink():
        raise ValueError(f"Refusing symlinked workspace entry: {target}")
    if target.exists():
        if kind == "dir" and not target.is_dir():
            raise ValueError(f"Expected directory: {target}")
        if kind == "file" and not target.is_file():
            raise ValueError(f"Expected regular file: {target}")
        real_parent = parent.resolve()
        real_target = target.resolve()
        if real_target.parent != real_parent:
            raise ValueError(f"Refusing uncontained path: {target} -> {real_target}")
    return target


def check_git_untracked_state(root: Path, dir_name: str = WORKSPACE_DIR) -> tuple[bool, list[str]]:
    """Return (ok, tracked_files). Refuses workspace state if git tracks files inside it."""
    if not (root / ".git").exists():
        return True, []
    try:
        res = subprocess.run(
            ["git", "ls-files", "--", dir_name],
            cwd=str(root),
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        if res.returncode != 0:
            return False, ["<git-ls-files-failed>"]
        tracked = [line.strip() for line in res.stdout.splitlines() if line.strip()]
        return len(tracked) == 0, tracked
    except (OSError, subprocess.SubprocessError):
        return False, ["<git-unavailable>"]


def _ensure_state_root(root: Path, dir_name: str = WORKSPACE_DIR) -> Path:
    ok, tracked = check_git_untracked_state(root, dir_name)
    if not ok:
        raise ValueError(f"Refusing workspace state: git tracks files under {dir_name}/ ({', '.join(tracked[:5])})")
    ws_dir = assert_contained(root, dir_name, kind="dir")
    ws_dir.mkdir(mode=0o700, exist_ok=True)
    gi = assert_contained(ws_dir, ".gitignore", kind="file")
    if not gi.exists() or gi.read_text(encoding="utf-8") != SELF_IGNORE:
        gi.write_text(SELF_IGNORE, encoding="utf-8")
    return ws_dir


def _atomic_write_text(path: Path, text: str) -> None:
    tmp = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    tmp.write_text(text, encoding="utf-8")
    os.replace(tmp, path)


def _git_branch_and_sha(root: Path) -> tuple[str, str]:
    branch, sha = "", ""
    try:
        b = subprocess.run(["git", "rev-parse", "--abbrev-ref", "HEAD"], cwd=str(root), capture_output=True, text=True, timeout=3, check=False)
        if b.returncode == 0:
            branch = b.stdout.strip()
        s = subprocess.run(["git", "rev-parse", "HEAD"], cwd=str(root), capture_output=True, text=True, timeout=3, check=False)
        if s.returncode == 0:
            sha = s.stdout.strip()
    except (OSError, subprocess.SubprocessError) as exc:
        logging.getLogger(__name__).debug("git branch/sha lookup skipped: %s", exc)
    return branch, sha


def prepare_workspace_plan(
    cwd: str | Path,
    *,
    slice_id: str,
    goal: str,
    plan_markdown: str,
    archetype: str = "build",
    mode: str = "fswarm",
    briefs: dict[str, str] | None = None,
    adr_flags: list[str] | None = None,
    bdr_flags: list[str] | None = None,
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Atomically stage .faserf-swarm/active/ with manifest.json, plan.md, and worker briefs."""
    clean_id = slice_id.strip()
    if not _SAFE_ID_RE.match(clean_id):
        raise ValueError(f"Invalid slice_id: {slice_id!r}")
    arch = archetype.strip().lower()
    if arch not in VALID_ARCHETYPES:
        raise ValueError(f"Invalid archetype: {archetype!r}")
    exec_mode = mode.strip().lower()
    if exec_mode not in VALID_MODES:
        raise ValueError(f"Invalid mode: {mode!r}")

    root = resolve_repo_root(cwd)
    ws_dir = _ensure_state_root(root, dir_name)
    active = assert_contained(ws_dir, ACTIVE_DIR, kind="dir")
    if active.exists():
        raise ValueError(f"Active workspace plan already exists at {active}; archive it first.")

    staging = assert_contained(ws_dir, f".staging-{clean_id}-{os.getpid()}", kind="dir")
    try:
        staging.mkdir(mode=0o700, exist_ok=False)
        (staging / "plan.md").write_text(plan_markdown.rstrip() + "\n", encoding="utf-8")
        brief_paths: list[str] = []
        if briefs:
            bdir = staging / BRIEFS_DIR
            bdir.mkdir(mode=0o700, exist_ok=True)
            for tid, content in briefs.items():
                clean_tid = str(tid).strip()
                if not _SAFE_ID_RE.match(clean_tid):
                    raise ValueError(f"Invalid task brief id: {tid!r}")
                bfile = assert_contained(bdir, f"{clean_tid}.md", kind="file")
                bfile.write_text(str(content).rstrip() + "\n", encoding="utf-8")
                brief_paths.append(f"{BRIEFS_DIR}/{clean_tid}.md")

        branch, base_sha = _git_branch_and_sha(root)
        manifest: dict[str, Any] = {
            "schema_version": 1,
            "slice_id": clean_id,
            "goal": goal.strip(),
            "archetype": arch,
            "mode": exec_mode,
            "status": "prepared",
            "branch": branch,
            "base_sha": base_sha,
            "plan_file": "plan.md",
            "briefs": sorted(brief_paths),
            "adr_flags": list(adr_flags or []),
            "bdr_flags": list(bdr_flags or []),
            "created_at": _utc_now(),
            "updated_at": _utc_now(),
        }
        (staging / MANIFEST_FILE).write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        os.replace(staging, active)
        return {"ok": True, "root": str(root), "active_dir": str(active), "manifest": manifest}
    except Exception:
        shutil.rmtree(staging, ignore_errors=True)
        raise


def get_workspace_status(cwd: str | Path = ".", *, dir_name: str = WORKSPACE_DIR) -> dict[str, Any]:
    """Read current .faserf-swarm/active/manifest.json and age in hours."""
    root = resolve_repo_root(cwd)
    ok, tracked = check_git_untracked_state(root, dir_name)
    if not ok:
        return {"ok": False, "refused": True, "tracked_files": tracked, "active": False, "root": str(root)}
    ws_dir = root / dir_name
    if not ws_dir.is_dir() or ws_dir.is_symlink():
        return {"ok": True, "active": False, "root": str(root), "manifest": None}
    active = ws_dir / ACTIVE_DIR
    mpath = active / MANIFEST_FILE
    if not active.is_dir() or active.is_symlink() or not mpath.is_file() or mpath.is_symlink():
        return {"ok": True, "active": False, "root": str(root), "manifest": None}
    try:
        manifest = json.loads(mpath.read_text(encoding="utf-8"))
    except (OSError, ValueError) as exc:
        return {"ok": False, "active": True, "root": str(root), "error": str(exc)}

    age_hours = 0.0
    created = str(manifest.get("created_at") or "")
    if created:
        try:
            dt = datetime.strptime(created, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=UTC)
            age_hours = round((datetime.now(UTC) - dt).total_seconds() / 3600.0, 2)
        except ValueError:
            age_hours = 0.0
    return {"ok": True, "active": True, "root": str(root), "active_dir": str(active), "age_hours": age_hours, "manifest": manifest}


def set_workspace_status(cwd: str | Path, status: str, *, dir_name: str = WORKSPACE_DIR) -> dict[str, Any]:
    """Transition active manifest status (prepared -> in_progress)."""
    st = status.strip().lower()
    if st not in ("prepared", "in_progress"):
        raise ValueError(f"Unsupported active status: {status!r}")
    info = get_workspace_status(cwd, dir_name=dir_name)
    if not info.get("active") or not isinstance(info.get("manifest"), dict):
        raise ValueError("No active workspace plan found.")
    manifest = dict(info["manifest"])
    manifest["status"] = st
    manifest["updated_at"] = _utc_now()
    mpath = Path(info["active_dir"]) / MANIFEST_FILE
    _atomic_write_text(mpath, json.dumps(manifest, indent=2, ensure_ascii=False) + "\n")
    return {"ok": True, "manifest": manifest}


def archive_workspace_plan(
    cwd: str | Path,
    *,
    reason: str = "completed",
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Archive .faserf-swarm/active/ into .faserf-swarm/archive/<stamp>-<slice_id>/."""
    info = get_workspace_status(cwd, dir_name=dir_name)
    if not info.get("active") or not isinstance(info.get("manifest"), dict):
        return {"ok": False, "error": "No active workspace plan to archive."}
    root = Path(info["root"])
    ws_dir = assert_contained(root, dir_name, kind="dir")
    active = assert_contained(ws_dir, ACTIVE_DIR, kind="dir")
    archive_root = assert_contained(ws_dir, ARCHIVE_DIR, kind="dir")
    archive_root.mkdir(mode=0o700, exist_ok=True)

    manifest = dict(info["manifest"])
    manifest["status"] = "archived"
    manifest["archive_reason"] = reason.strip() or "completed"
    manifest["archived_at"] = _utc_now()
    manifest["updated_at"] = manifest["archived_at"]
    _atomic_write_text(active / MANIFEST_FILE, json.dumps(manifest, indent=2, ensure_ascii=False) + "\n")

    slice_id = str(manifest.get("slice_id") or "slice")
    base_name = f"{_utc_stamp()}-{slice_id}"
    dest = archive_root / base_name
    counter = 1
    while dest.exists():
        dest = archive_root / f"{base_name}-{counter}"
        counter += 1
    os.replace(active, dest)
    return {"ok": True, "archived_to": str(dest), "manifest": manifest}

"""Compact session recap & copyable Preserve: compaction payload builder."""

from __future__ import annotations

import subprocess
from pathlib import Path
from typing import Any

from project_state import get_project_status, list_backlog
from review_state import list_review_runs
from workspace_state import get_workspace_status, resolve_repo_root


def _git_changed_files(root: Path, *, limit: int = 12) -> list[str]:
    if not (root / ".git").exists():
        return []
    try:
        res = subprocess.run(
            ["git", "status", "--porcelain"],
            cwd=str(root),
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=3,
            check=False,
        )
        if res.returncode != 0:
            return []
        files = [ln[3:].strip() for ln in res.stdout.splitlines() if len(ln) > 3]
        return files[:limit]
    except (OSError, subprocess.SubprocessError):
        return []


def build_session_recap(cwd: str | Path = ".") -> dict[str, Any]:
    """Build a crisp 2-sentence status recap plus copyable Preserve: compaction block."""
    root = resolve_repo_root(cwd)
    ws = get_workspace_status(root)
    proj = get_project_status(root)
    changed = _git_changed_files(root)
    backlog = list_backlog(root, include_done=False)
    reviews = list_review_runs(limit=3)

    manifest = ws.get("manifest") if isinstance(ws.get("manifest"), dict) else {}
    goal = str(manifest.get("goal") or f"Working in {root.name}")
    slice_id = str(manifest.get("slice_id") or "")
    status = str(manifest.get("status") or ("dirty" if changed else "clean"))

    latest_rev = reviews[0] if reviews else {}
    rev_note = (
        f"Latest review: {latest_rev.get('lens')}={latest_rev.get('verdict') or latest_rev.get('status')}."
        if latest_rev
        else ""
    )

    if slice_id:
        recap = f"Active slice {slice_id} ({status}) in {root.name}: {goal}. "
    else:
        recap = f"Workspace {root.name} has {len(changed)} uncommitted file(s) and {len(backlog)} open backlog item(s). "
    if changed:
        recap += f"Next: verify and commit changes in {', '.join(changed[:4])}."
    elif backlog:
        recap += f"Next: tackle backlog item '{backlog[0].get('title', '')[:60]}'."
    else:
        recap += rev_note or "Next: ready for new task."

    preserve_parts = [f"goal={goal}"]
    if slice_id:
        preserve_parts.append(f"active_slice={slice_id} (.faserf-swarm/active/manifest.json)")
    if changed:
        preserve_parts.append(f"modified_files=[{', '.join(changed[:8])}]")
    if proj.get("stale_count"):
        preserve_parts.append(f"brief_stale={proj['stale_count']}")
    if backlog:
        preserve_parts.append(f"open_backlog={len(backlog)}")
    if latest_rev:
        preserve_parts.append(f"last_review={latest_rev.get('lens')}:{latest_rev.get('verdict') or latest_rev.get('status')}")
    preserve_block = "Preserve: " + "; ".join(preserve_parts)

    return {
        "ok": True,
        "repo": root.name,
        "recap": recap.strip(),
        "preserve_block": preserve_block,
        "changed_files": changed,
        "active_slice": slice_id or None,
        "open_backlog": len(backlog),
        "latest_review": latest_rev or None,
    }

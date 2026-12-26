"""Per-project stack detection, SHA-256 brief freshness, project brief & local backlog."""

from __future__ import annotations

import hashlib
import json
import os
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from workspace_state import (
    WORKSPACE_DIR,
    assert_contained,
    check_git_untracked_state,
    resolve_repo_root,
)

PROJECT_FILE = "project.json"
BACKLOG_FILE = "backlog.json"
LOCAL_BRIEF_FILE = "project-brief.md"
COMMITTED_BRIEF_REL = Path(".agents") / "rules" / "project-brief.md"

_KEY_MANIFEST_FILES: tuple[str, ...] = (
    "package.json",
    "package-lock.json",
    "pnpm-lock.yaml",
    "yarn.lock",
    "pyproject.toml",
    "requirements.txt",
    "Cargo.toml",
    "go.mod",
    "build.gradle.kts",
    "settings.gradle.kts",
    "Makefile",
    "Dockerfile",
    "docker-compose.yml",
    "compose.yaml",
)


def _utc_now() -> str:
    return datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def _sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as fh:
        for chunk in iter(lambda: fh.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()[:16]


def compute_project_fingerprint(root: Path) -> dict[str, str]:
    """Compute deterministic SHA-256 prefixes for key manifests and CI workflows."""
    hashes: dict[str, str] = {}
    for rel in _KEY_MANIFEST_FILES:
        fp = root / rel
        if fp.is_file() and not fp.is_symlink():
            try:
                hashes[rel] = _sha256_file(fp)
            except OSError:
                continue
    wf_dir = root / ".github" / "workflows"
    if wf_dir.is_dir() and not wf_dir.is_symlink():
        for wf in sorted(wf_dir.glob("*.y*ml"))[:40]:
            if wf.is_file() and not wf.is_symlink():
                try:
                    hashes[f".github/workflows/{wf.name}"] = _sha256_file(wf)
                except OSError:
                    continue
    return hashes


def detect_project_stack(root: Path) -> dict[str, Any]:
    """Detect languages, package managers, and test/lint entrypoints deterministically."""
    stack: list[str] = []
    if (root / "pyproject.toml").is_file() or (root / "requirements.txt").is_file():
        stack.append("python")
    if (root / "package.json").is_file():
        stack.append("node")
    if (root / "Cargo.toml").is_file():
        stack.append("rust")
    if (root / "go.mod").is_file():
        stack.append("go")
    if (root / "build.gradle.kts").is_file() or (root / "settings.gradle.kts").is_file():
        stack.append("gradle-kotlin")
    if list(root.glob("*.sln")) or list(root.glob("*.csproj")):
        stack.append("dotnet")
    if (root / "custom_components").is_dir():
        stack.append("home-assistant")
    return {
        "name": root.name,
        "stack": stack or ["generic"],
        "has_agents_md": (root / "AGENTS.md").is_file(),
        "has_adr_index": (root / "docs" / "adr" / "INDEX.md").is_file(),
        "has_bdr_index": (root / "docs" / "bdr" / "INDEX.md").is_file(),
        "fingerprint": compute_project_fingerprint(root),
    }


def _ensure_ws(root: Path, dir_name: str = WORKSPACE_DIR) -> Path:
    ok, tracked = check_git_untracked_state(root, dir_name)
    if not ok:
        raise ValueError(f"Refusing project state: git tracks files under {dir_name}/ ({', '.join(tracked[:5])})")
    ws_dir = assert_contained(root, dir_name, kind="dir")
    ws_dir.mkdir(mode=0o700, exist_ok=True)
    gi = assert_contained(ws_dir, ".gitignore", kind="file")
    if not gi.exists():
        gi.write_text("*\n", encoding="utf-8")
    return ws_dir


def _atomic_json(path: Path, data: Any) -> None:
    tmp = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def get_project_status(cwd: str | Path = ".", *, dir_name: str = WORKSPACE_DIR) -> dict[str, Any]:
    """Return project setup status, fingerprint staleness count, brief path, and backlog count."""
    root = resolve_repo_root(cwd)
    ok, tracked = check_git_untracked_state(root, dir_name)
    if not ok:
        return {"ok": False, "refused": True, "tracked_files": tracked, "root": str(root)}

    ws_dir = root / dir_name
    pfile = ws_dir / PROJECT_FILE
    bfile = ws_dir / BACKLOG_FILE
    open_backlog = 0
    if bfile.is_file() and not bfile.is_symlink():
        try:
            items = json.loads(bfile.read_text(encoding="utf-8"))
            if isinstance(items, list):
                open_backlog = sum(1 for i in items if isinstance(i, dict) and i.get("status", "open") == "open")
        except (OSError, ValueError):
            open_backlog = 0

    detected = detect_project_stack(root)
    if not pfile.is_file() or pfile.is_symlink():
        return {
            "ok": True,
            "configured": False,
            "root": str(root),
            "detected": detected,
            "stale_files": [],
            "stale_count": 0,
            "open_backlog": open_backlog,
            "brief_path": str(root / COMMITTED_BRIEF_REL) if (root / COMMITTED_BRIEF_REL).is_file() else "",
        }

    saved = json.loads(pfile.read_text(encoding="utf-8"))
    saved_fp = saved.get("fingerprint") if isinstance(saved.get("fingerprint"), dict) else {}
    cur_fp = detected["fingerprint"]
    stale = sorted(set(saved_fp.keys()) ^ set(cur_fp.keys()) | {k for k in saved_fp if k in cur_fp and saved_fp[k] != cur_fp[k]})
    brief_mode = str(saved.get("brief_mode") or "committed")
    brief_path = str(ws_dir / LOCAL_BRIEF_FILE) if brief_mode == "local" else str(root / COMMITTED_BRIEF_REL)
    return {
        "ok": True,
        "configured": True,
        "root": str(root),
        "project": saved,
        "detected": detected,
        "stale_files": stale,
        "stale_count": len(stale),
        "open_backlog": open_backlog,
        "brief_mode": brief_mode,
        "brief_path": brief_path if Path(brief_path).is_file() else "",
    }


def init_project_setup(
    cwd: str | Path = ".",
    *,
    brief_mode: str = "committed",
    brief_content: str = "",
    trackers: list[str] | None = None,
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Save detected project fingerprint, trackers, and optional lean project brief."""
    root = resolve_repo_root(cwd)
    ws_dir = _ensure_ws(root, dir_name)
    detected = detect_project_stack(root)
    mode = "local" if brief_mode == "local" else "committed"
    record = {
        "schema_version": 1,
        "name": detected["name"],
        "stack": detected["stack"],
        "brief_mode": mode,
        "trackers": list(trackers or []),
        "fingerprint": detected["fingerprint"],
        "checked_at": _utc_now(),
    }
    _atomic_json(assert_contained(ws_dir, PROJECT_FILE, kind="file"), record)
    written_brief = ""
    if brief_content.strip():
        if mode == "local":
            bp = assert_contained(ws_dir, LOCAL_BRIEF_FILE, kind="file")
            bp.write_text(brief_content.rstrip() + "\n", encoding="utf-8")
            written_brief = str(bp)
        else:
            bp = root / COMMITTED_BRIEF_REL
            bp.parent.mkdir(parents=True, exist_ok=True)
            body = brief_content.rstrip() + "\n"
            if not body.startswith("---\n"):
                body = "---\ntrigger: always_on\ndescription: Project engineering brief\n---\n\n" + body
            bp.write_text(body, encoding="utf-8")
            written_brief = str(bp)
    return {"ok": True, "project": record, "brief_path": written_brief}


def mark_project_fresh(cwd: str | Path = ".", *, dir_name: str = WORKSPACE_DIR) -> dict[str, Any]:
    """Refresh stored SHA-256 fingerprint after reviewing/updating the project brief."""
    root = resolve_repo_root(cwd)
    ws_dir = _ensure_ws(root, dir_name)
    pfile = assert_contained(ws_dir, PROJECT_FILE, kind="file")
    data = json.loads(pfile.read_text(encoding="utf-8")) if pfile.is_file() else {"schema_version": 1, "name": root.name}
    detected = detect_project_stack(root)
    data["stack"] = detected["stack"]
    data["fingerprint"] = detected["fingerprint"]
    data["checked_at"] = _utc_now()
    _atomic_json(pfile, data)
    return {"ok": True, "checked_at": data["checked_at"], "tracked_files": len(data["fingerprint"])}


def list_backlog(cwd: str | Path = ".", *, include_done: bool = False, dir_name: str = WORKSPACE_DIR) -> list[dict[str, Any]]:
    """Return local machine-scoped backlog items from .faserf-swarm/backlog.json."""
    root = resolve_repo_root(cwd)
    bfile = root / dir_name / BACKLOG_FILE
    if not bfile.is_file() or bfile.is_symlink():
        return []
    try:
        items = json.loads(bfile.read_text(encoding="utf-8"))
        if not isinstance(items, list):
            return []
        return [i for i in items if isinstance(i, dict) and (include_done or i.get("status", "open") == "open")]
    except (OSError, ValueError):
        return []


def add_backlog_item(
    cwd: str | Path,
    title: str,
    *,
    priority: str = "P2",
    notes: str = "",
    dir_name: str = WORKSPACE_DIR,
) -> dict[str, Any]:
    """Append a deferred work item to .faserf-swarm/backlog.json."""
    root = resolve_repo_root(cwd)
    ws_dir = _ensure_ws(root, dir_name)
    bfile = assert_contained(ws_dir, BACKLOG_FILE, kind="file")
    items = list_backlog(root, include_done=True, dir_name=dir_name)
    next_id = f"BL-{len(items) + 1:03d}"
    entry = {
        "id": next_id,
        "title": title.strip()[:160],
        "priority": priority.strip().upper() or "P2",
        "notes": notes.strip()[:500],
        "status": "open",
        "created_at": _utc_now(),
    }
    items.append(entry)
    _atomic_json(bfile, items)
    return {"ok": True, "item": entry, "open_count": sum(1 for i in items if i.get("status") == "open")}


def close_backlog_item(cwd: str | Path, item_id: str, *, dir_name: str = WORKSPACE_DIR) -> dict[str, Any]:
    """Mark a local backlog item as done."""
    root = resolve_repo_root(cwd)
    ws_dir = _ensure_ws(root, dir_name)
    bfile = assert_contained(ws_dir, BACKLOG_FILE, kind="file")
    items = list_backlog(root, include_done=True, dir_name=dir_name)
    found = False
    for item in items:
        if str(item.get("id", "")).upper() == item_id.strip().upper():
            item["status"] = "done"
            item["closed_at"] = _utc_now()
            found = True
            break
    if not found:
        return {"ok": False, "error": f"Backlog item not found: {item_id}"}
    _atomic_json(bfile, items)
    return {"ok": True, "id": item_id.strip().upper()}

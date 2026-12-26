"""Per-workspace HEAD-bound swarm_handoff state and live 3-lens review run ledger."""

from __future__ import annotations

import hashlib
import json
import os
import subprocess
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from config_store import suite_data_dir


def _utc_now() -> str:
    return datetime.now(UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def _workspace_key(cwd: str | Path) -> str:
    norm = str(Path(cwd).resolve()).lower() if os.name == "nt" else str(Path(cwd).resolve())
    return hashlib.sha256(norm.encode("utf-8")).hexdigest()[:16]


def review_state_dir() -> Path:
    d = suite_data_dir() / "review-state"
    d.mkdir(parents=True, exist_ok=True)
    return d


def review_runs_dir() -> Path:
    d = suite_data_dir() / "review-runs"
    d.mkdir(parents=True, exist_ok=True)
    return d


def git_head_sha(cwd: str | Path) -> str:
    try:
        res = subprocess.run(
            ["git", "rev-parse", "HEAD"],
            cwd=str(Path(cwd).resolve()),
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        return res.stdout.strip() if res.returncode == 0 else ""
    except (OSError, subprocess.SubprocessError):
        return ""


def record_swarm_handoff(
    cwd: str | Path,
    *,
    lens: str,
    model: str,
    step_index: int = 0,
    head_sha: str | None = None,
) -> dict[str, Any]:
    """Record an authorized Phase 4 native /swarm reviewer handoff bound to current HEAD."""
    sha = head_sha if head_sha is not None else git_head_sha(cwd)
    key = _workspace_key(cwd)
    path = review_state_dir() / f"{key}.json"
    state: dict[str, Any] = {}
    if path.is_file():
        try:
            loaded = json.loads(path.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                state = loaded
        except (OSError, ValueError):
            state = {}
    handoffs = state.setdefault("handoffs", {})
    handoffs[lens] = {
        "lens": lens,
        "head_sha": sha,
        "model": model,
        "step_index": step_index,
        "recorded_at": _utc_now(),
    }
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    os.replace(tmp, path)
    return handoffs[lens]


def has_valid_swarm_handoff(cwd: str | Path, *, lens: str | None = None) -> bool:
    """Return True if a swarm_handoff is recorded matching current workspace HEAD."""
    key = _workspace_key(cwd)
    path = review_state_dir() / f"{key}.json"
    if not path.is_file():
        return False
    try:
        state = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return False
    handoffs = state.get("handoffs") if isinstance(state, dict) else None
    if not isinstance(handoffs, dict) or not handoffs:
        return False
    cur_sha = git_head_sha(cwd)
    targets = [handoffs.get(lens)] if lens else list(handoffs.values())
    for item in targets:
        if not isinstance(item, dict):
            continue
        if not cur_sha or item.get("head_sha") == cur_sha:
            return True
    return False


def create_review_run(
    *,
    run_id: str,
    lens: str,
    cwd: str | Path,
    chain: list[dict[str, Any]],
) -> dict[str, Any]:
    """Create a live review run record readable by Mission Control UI."""
    record: dict[str, Any] = {
        "id": run_id,
        "lens": lens,
        "cwd": str(Path(cwd).resolve()),
        "status": "running",
        "verdict": "",
        "cancel_requested": False,
        "chain": chain,
        "attempts": [],
        "output_preview": "",
        "started_at": _utc_now(),
        "updated_at": _utc_now(),
    }
    save_review_run(record)
    return record


def save_review_run(record: dict[str, Any]) -> None:
    record["updated_at"] = _utc_now()
    path = review_runs_dir() / f"{record['id']}.json"
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(record, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def load_review_run(run_id: str) -> dict[str, Any] | None:
    path = review_runs_dir() / f"{run_id}.json"
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else None
    except (OSError, ValueError):
        return None


def request_cancel_review_run(run_id: str) -> dict[str, Any]:
    """Set cooperative cancellation flag on an active review run."""
    rec = load_review_run(run_id)
    if not rec:
        return {"ok": False, "error": f"Review run not found: {run_id}"}
    rec["cancel_requested"] = True
    if rec.get("status") == "running":
        rec["status"] = "cancelling"
    save_review_run(rec)
    return {"ok": True, "id": run_id, "status": rec["status"]}


def is_review_cancelled(run_id: str) -> bool:
    rec = load_review_run(run_id)
    return bool(rec and rec.get("cancel_requested"))


def list_review_runs(limit: int = 20) -> list[dict[str, Any]]:
    """Return recent 3-lens review runs sorted newest-first."""
    runs: list[dict[str, Any]] = []
    for fp in sorted(review_runs_dir().glob("*.json"), key=lambda p: p.stat().st_mtime, reverse=True)[:limit]:
        try:
            data = json.loads(fp.read_text(encoding="utf-8"))
            if isinstance(data, dict):
                runs.append(data)
        except (OSError, ValueError):
            continue
    return runs

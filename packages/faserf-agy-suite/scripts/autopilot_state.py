"""Per-conversation session persistence and QuotaNap handoff helpers for /autopilot."""

from __future__ import annotations

import json
import os
import re
import time
from pathlib import Path
from typing import Any

from workspace_state import WORKSPACE_DIR, resolve_repo_root

AUTOPILOT_DIR = "autopilot"
SESSIONS_SUBDIR = "sessions"
SESSION_FILE = "session.json"
HANDOFF_DIR = ".quotanap"
HANDOFF_FILE = "handoff.json"

_SAFE_CONV_RE = re.compile(r"[^A-Za-z0-9._-]+")


def _safe_conv_slug(conv_id: str) -> str:
    return _SAFE_CONV_RE.sub("_", str(conv_id or "").strip()).strip("_")[:64] or "default"


def resolve_conversation_id(conversation_id: str = "") -> str:
    """Resolve explicit conversation ID or fall back to AGY_CONVERSATION_ID env var."""
    return str(conversation_id or "").strip() or os.environ.get("AGY_CONVERSATION_ID", "").strip()


def _root_path(cwd: str | Path, *, resolved: bool = False) -> Path:
    return Path(cwd) if resolved else resolve_repo_root(cwd)


def _session_path(cwd: str | Path, *, resolved: bool = False) -> Path:
    return _root_path(cwd, resolved=resolved) / WORKSPACE_DIR / AUTOPILOT_DIR / SESSION_FILE


def _conv_session_path(cwd: str | Path, conv_id: str, *, resolved: bool = False) -> Path:
    return _root_path(cwd, resolved=resolved) / WORKSPACE_DIR / AUTOPILOT_DIR / SESSIONS_SUBDIR / f"{_safe_conv_slug(conv_id)}.json"


def _read_json_dict(path: Path) -> dict[str, Any] | None:
    if not path.is_file():
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else None
    except (OSError, ValueError):
        return None


def _write_json_atomic(path: Path, data: dict[str, Any]) -> Path:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    tmp.replace(path)
    return path


def load_autopilot_session(cwd: str | Path = ".", *, conversation_id: str = "", resolved: bool = False) -> dict[str, Any] | None:
    """Load session for `conversation_id` when given, falling back safely to legacy `session.json`."""
    cid = str(conversation_id or "").strip()
    root = _root_path(cwd, resolved=resolved)
    if cid:
        conv_data = _read_json_dict(_conv_session_path(root, cid, resolved=True))
        if conv_data is not None:
            return conv_data
        legacy = _read_json_dict(_session_path(root, resolved=True))
        if legacy is not None:
            leg_cid = str(legacy.get("conversation_id") or "").strip()
            if not leg_cid or leg_cid == cid:
                return legacy
        return None
    return _read_json_dict(_session_path(root, resolved=True))


def save_autopilot_session(cwd: str | Path, session: dict[str, Any], *, resolved: bool = False) -> Path:
    """Persist session atomically under its per-conversation file without clobbering sibling active sessions."""
    session["updated_at"] = int(time.time())
    cid = str(session.get("conversation_id") or "").strip()
    root = _root_path(cwd, resolved=resolved)
    legacy_path = _session_path(root, resolved=True)
    if not cid:
        return _write_json_atomic(legacy_path, session)
    conv_path = _write_json_atomic(_conv_session_path(root, cid, resolved=True), session)
    existing = _read_json_dict(legacy_path)
    if existing is None:
        _write_json_atomic(legacy_path, session)
    else:
        ex_cid = str(existing.get("conversation_id") or "").strip()
        ex_active = existing.get("status") == "active"
        if (
            not ex_active
            or not ex_cid
            or ex_cid == cid
            or existing.get("session_id") == session.get("session_id")
        ):
            _write_json_atomic(legacy_path, session)
    return conv_path


def write_quotanap_handoff(
    cwd: str | Path,
    session: dict[str, Any],
    *,
    completed: bool,
    next_action: str = "",
    resolved: bool = False,
) -> Path:
    """Write QuotaNap-compatible `.quotanap/handoff.json` checkpoint."""
    root = _root_path(cwd, resolved=resolved)
    hp = root / HANDOFF_DIR / HANDOFF_FILE
    hp.parent.mkdir(parents=True, exist_ok=True)
    payload = {
        "completed": completed,
        "goal": session.get("custom_instructions") or f"/autopilot ({session.get('mode')}) on {root.name}",
        "current_phase": f"wave_{session.get('waves_completed', 0) + 1}",
        "completed_steps": [w.get("title") for w in (session.get("history") or [])[-12:] if w.get("outcome") == "completed"],
        "working_set": [],
        "next_action": next_action or "Run /autopilot resume",
        "blockers": [session.get("stop_reason")] if session.get("stop_reason") else [],
        "autopilot_session_id": session.get("session_id"),
        "updated_at": int(time.time()),
    }
    hp.write_text(json.dumps(payload, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return hp

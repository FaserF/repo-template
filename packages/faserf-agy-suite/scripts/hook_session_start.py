#!/usr/bin/env python3
"""SessionStart hook injecting self-host topology, workspace plan/brief/backlog & review notices."""

from __future__ import annotations

import json
import logging
import sys
from pathlib import Path
from typing import Any

sys.path.insert(0, str(Path(__file__).resolve().parent))
from config_store import load_config  # noqa: E402
from host_topology import format_topology_banner  # noqa: E402
from project_state import get_project_status  # noqa: E402
from update_check import check_for_updates  # noqa: E402
from workspace_state import get_workspace_status  # noqa: E402

logger = logging.getLogger("faserf_agy_suite.hook_session_start")


def build_session_notices(payload: dict[str, Any], *, cfg: dict[str, Any] | None = None) -> list[str]:
    """Build compact SessionStart context lines for topology, workspace, brief, backlog & updates."""
    lines = [format_topology_banner()]
    if payload.get("isSubagent") or payload.get("subagent") or payload.get("parentConversationId"):
        return lines

    active_cfg = cfg or load_config(include_env=False)
    ws_cfg = active_cfg.get("modules", {}).get("workspace", {})
    ws_paths = payload.get("workspacePaths") if isinstance(payload.get("workspacePaths"), list) else []
    cwd = str(payload.get("cwd") or (ws_paths[0] if ws_paths else "") or payload.get("workspacePath") or "").strip()

    if ws_cfg.get("enabled", True) and ws_cfg.get("surface_on_session_start", True) and cwd and Path(cwd).exists():
        dir_name = str(ws_cfg.get("dir_name") or ".faserf-swarm")
        ws = get_workspace_status(cwd, dir_name=dir_name)
        if ws.get("refused"):
            lines.append(f"[WORKSPACE REFUSED] Git tracks files under {dir_name}/ — untrack them before using workspace state.")
        elif ws.get("active") and isinstance(ws.get("manifest"), dict):
            m = ws["manifest"]
            lines.append(
                f"[ACTIVE PLAN] slice={m.get('slice_id')} status={m.get('status')} mode={m.get('mode')} "
                f"age={ws.get('age_hours', 0)}h ({dir_name}/active/manifest.json) — ask user before resuming."
            )

        proj = get_project_status(cwd, dir_name=dir_name)
        if proj.get("ok"):
            det = proj.get("detected") or {}
            if proj.get("stale_count"):
                lines.append(f"[PROJECT BRIEF STALE] {proj['stale_count']} key file(s) changed since last check — run `suite_cli.py project mark-fresh` after updating.")
            if proj.get("brief_mode") == "local" and proj.get("brief_path"):
                lines.append(f"[LOCAL PROJECT BRIEF] Read `{proj['brief_path']}` for project conventions.")
            if proj.get("open_backlog"):
                lines.append(f"[LOCAL BACKLOG] {proj['open_backlog']} open item(s) in {dir_name}/backlog.json.")
            idx_hits = [p for p, flag in (("docs/adr/INDEX.md", det.get("has_adr_index")), ("docs/bdr/INDEX.md", det.get("has_bdr_index"))) if flag]
            if idx_hits:
                lines.append(f"[DECISION INDEXES] Read {', '.join(idx_hits)} before architectural changes.")

    rl = active_cfg.get("modules", {}).get("review_lens", {})
    if rl.get("enabled", True):
        chain = [str(s.get("backend") or "") for s in (rl.get("fallback_chain") or []) if isinstance(s, dict) and s.get("backend")]
        if chain:
            lines.append(f"[3-LENS REVIEW] Chain: {' -> '.join(chain)} (plan_review={'on' if rl.get('plan_review_enabled') else 'off'}).")

    scrum_cfg = active_cfg.get("modules", {}).get("scrum", {})
    if scrum_cfg.get("enabled", True) and scrum_cfg.get("inject_on_session_start", True) and cwd:
        try:
            from scrum_bridge import fetch_repo_active_scrum_context

            ctx = fetch_repo_active_scrum_context(cwd, timeout=1.5)
            if ctx:
                lines.append(ctx)
        except Exception as exc:  # noqa: BLE001
            logger.debug("Skipping Scrum SessionStart context: %s", exc)

    upd = check_for_updates(cfg=active_cfg)
    if upd.get("update_available"):
        lines.append(
            f"[PLUGIN UPDATE] faserf-agy-suite v{upd['latest']} available (installed v{upd['current']}); "
            "run `suite_cli.py update status` or disable alerts in Settings."
        )
    return lines


def main() -> int:
    payload: dict[str, Any] = {}
    try:
        raw = sys.stdin.read()
        if raw.strip():
            parsed = json.loads(raw)
            if isinstance(parsed, dict):
                payload = parsed
    except (OSError, ValueError) as exc:
        logger.debug("Ignoring stdin read error in SessionStart hook: %s", exc)
    from hook_mascot_tracker import notify_mascot_event

    notify_mascot_event("SessionStart", payload)
    msg = "\n".join(build_session_notices(payload))
    print(json.dumps({"injectSteps": [{"systemMessage": {"systemMessage": msg}}]}, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

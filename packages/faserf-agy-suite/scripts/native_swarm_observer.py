"""Read-only native /swarm observer, chronological feed aggregator & interaction graph builder."""

from __future__ import annotations

import json
import logging
import os
import re
from datetime import UTC, datetime
from pathlib import Path
from typing import Any

from config_store import gemini_dir
from fswarm_routing import load_state as load_fswarm_state
from project_state import get_project_status
from review_state import list_review_runs
from workspace_state import get_workspace_status
from worktree_manager import list_worktrees

_MENTION_RE = re.compile(r"@([a-z0-9][a-z0-9_-]{0,31})\b", re.IGNORECASE)
_BOARD_LINE_RE = re.compile(r"^\[([^\]]+)\]\s+([^:]+):\s*(.*)$")


def _app_brain_dir() -> Path:
    env_dir = os.environ.get("AGY_APP_DATA_DIR", "").strip()
    if env_dir:
        return Path(env_dir).expanduser() / "brain"
    return gemini_dir().parent / ".gemini" / "antigravity-cli" / "brain" if gemini_dir().name == ".gemini" else gemini_dir() / "antigravity-cli" / "brain"


def _iso_from_mtime(ts: float) -> str:
    return datetime.fromtimestamp(ts, tz=UTC).strftime("%Y-%m-%dT%H:%M:%SZ")


def _parse_native_swarm_dir(conv_dir: Path) -> dict[str, Any] | None:
    swarm_dir = conv_dir / ".system_generated" / "swarm"
    if not swarm_dir.is_dir():
        return None
    plan_file = swarm_dir / "plan.json"
    plan_data: dict[str, Any] = {}
    if plan_file.is_file():
        try:
            loaded = json.loads(plan_file.read_text(encoding="utf-8"))
            if isinstance(loaded, dict):
                plan_data = loaded
        except (OSError, ValueError):
            plan_data = {}

    members: list[dict[str, Any]] = []
    swarm_title = ""
    members_file = swarm_dir / "members.json"
    roster_file = swarm_dir / "roster.json"
    if members_file.is_file():
        try:
            mdata = json.loads(members_file.read_text(encoding="utf-8"))
            if isinstance(mdata, dict):
                swarm_title = str(mdata.get("title") or "")
                raw_members = mdata.get("members")
                if isinstance(raw_members, dict):
                    for m_name, info in raw_members.items():
                        if not isinstance(info, dict):
                            continue
                        if info.get("killed"):
                            state = "killed"
                        else:
                            state = str(info.get("phase") or info.get("desired_state") or "waiting").lower()
                        members.append({
                            "id": f"native:{m_name}",
                            "name": str(m_name),
                            "source": "native",
                            "state": state,
                            "model": str(info.get("applied_model") or info.get("model") or info.get("desired_model") or ""),
                            "workspace": str(info.get("workspace_mode") or info.get("workspace") or "inherit"),
                        })
                elif isinstance(raw_members, list):
                    for m in raw_members:
                        if isinstance(m, dict) and m.get("name"):
                            members.append({
                                "id": f"native:{m['name']}",
                                "name": str(m["name"]),
                                "source": "native",
                                "state": str(m.get("state") or m.get("phase") or "waiting").lower(),
                                "model": str(m.get("model") or m.get("applied_model") or ""),
                                "workspace": str(m.get("workspace") or m.get("workspace_mode") or "inherit"),
                            })
        except (OSError, ValueError) as exc:
            logging.getLogger(__name__).debug("native plan.json read skipped: %s", exc)
    elif roster_file.is_file():
        try:
            roster = json.loads(roster_file.read_text(encoding="utf-8"))
            items = roster.get("members") if isinstance(roster, dict) else roster
            if isinstance(items, list):
                for m in items:
                    if isinstance(m, dict) and m.get("name"):
                        members.append({
                            "id": f"native:{m['name']}",
                            "name": str(m["name"]),
                            "source": "native",
                            "state": str(m.get("state") or "waiting").lower(),
                            "model": str(m.get("model") or ""),
                            "workspace": str(m.get("workspace") or "inherit"),
                        })
        except (OSError, ValueError) as exc:
            logging.getLogger(__name__).debug("native roster.json read skipped: %s", exc)

    posts: list[dict[str, Any]] = []
    board_jsonl = swarm_dir / "board.jsonl"
    board_md = swarm_dir / "board.md"
    if board_jsonl.is_file():
        try:
            fallback_at = _iso_from_mtime(board_jsonl.stat().st_mtime)
            for idx, line in enumerate(board_jsonl.read_text(encoding="utf-8", errors="replace").splitlines()[-80:], start=1):
                if not line.strip():
                    continue
                obj = json.loads(line)
                if not isinstance(obj, dict):
                    continue
                seq = int(obj.get("seq") or idx)
                sender = str(obj.get("from") or obj.get("agent") or "coordinator")
                text = str(obj.get("text") or obj.get("body") or "")[:2000]
                posts.append({
                    "key": f"native:{conv_dir.name}:{seq}",
                    "source": "native",
                    "seq": seq,
                    "from": f"native:{sender}",
                    "from_label": sender,
                    "kind": str(obj.get("kind") or "post"),
                    "text": text,
                    "at": str(obj.get("at") or obj.get("timestamp") or obj.get("time") or fallback_at),
                })
        except (OSError, ValueError) as exc:
            logging.getLogger(__name__).debug("native board.jsonl read skipped: %s", exc)
    elif board_md.is_file():
        try:
            mtime = _iso_from_mtime(board_md.stat().st_mtime)
            for seq, line in enumerate(board_md.read_text(encoding="utf-8", errors="replace").splitlines()[-80:], start=1):
                m = _BOARD_LINE_RE.match(line.strip())
                if not m:
                    continue
                posts.append({
                    "key": f"native:{conv_dir.name}:{seq}",
                    "source": "native",
                    "seq": seq,
                    "from": f"native:{m.group(2).strip()}",
                    "from_label": m.group(2).strip(),
                    "kind": "post",
                    "text": m.group(3).strip()[:2000],
                    "at": m.group(1).strip() or mtime,
                })
        except OSError as exc:
            logging.getLogger(__name__).debug("native board.md read skipped: %s", exc)

    known_names = {m["name"] for m in members}
    for p in posts:
        if p["from_label"] not in known_names:
            known_names.add(p["from_label"])
            members.append({
                "id": f"native:{p['from_label']}",
                "name": p["from_label"],
                "source": "native",
                "state": "active",
                "model": "",
                "workspace": "inherit",
            })

    goal_obj = plan_data.get("goal") if isinstance(plan_data.get("goal"), dict) else {}
    goal_title = str(goal_obj.get("title") or plan_data.get("goalTitle") or plan_data.get("goal_title") or swarm_title or conv_dir.name)
    goal_line = str(goal_obj.get("line") or plan_data.get("goalLine") or plan_data.get("goal_line") or "")
    mtime = max((f.stat().st_mtime for f in swarm_dir.iterdir() if f.is_file()), default=swarm_dir.stat().st_mtime)
    return {
        "conv_id": conv_dir.name,
        "goal_title": goal_title,
        "goal_line": goal_line,
        "updated_at": _iso_from_mtime(mtime),
        "mtime": mtime,
        "members": members,
        "posts": posts,
    }


def observe_native_swarms(brain_dir: Path | None = None, *, limit: int = 5) -> list[dict[str, Any]]:
    """Discover recent native Antigravity /swarm directories read-only."""
    base = brain_dir or _app_brain_dir()
    if not base.is_dir():
        return []
    found: list[dict[str, Any]] = []
    for entry in base.iterdir():
        if not entry.is_dir() or entry.is_symlink():
            continue
        parsed = _parse_native_swarm_dir(entry)
        if parsed:
            found.append(parsed)
    found.sort(key=lambda item: float(item.get("mtime") or 0), reverse=True)
    return found[:limit]


def build_mission_control_snapshot(
    cwd: str | Path = ".",
    *,
    brain_dir: Path | None = None,
) -> dict[str, Any]:
    """Build unified Live Mission Control payload: members, merged board feed, graph, worktrees & review runs."""
    swarms = observe_native_swarms(brain_dir)
    active_swarm = swarms[0] if swarms else None

    members: list[dict[str, Any]] = list(active_swarm["members"]) if active_swarm else []
    posts: list[dict[str, Any]] = list(active_swarm["posts"]) if active_swarm else []

    fstate = load_fswarm_state()
    last_run = fstate.get("last_run") if isinstance(fstate, dict) else None
    if isinstance(last_run, dict):
        run_ts = str(last_run.get("ts") or last_run.get("updated_at") or _iso_from_mtime(0))
        for res in (last_run.get("results") or [])[:25]:
            if not isinstance(res, dict):
                continue
            tid = str(res.get("id") or "task")
            backend = str(res.get("backend_used") or "fleet")
            mid = f"fswarm:{tid}"
            members.append({
                "id": mid,
                "name": tid,
                "source": "fswarm",
                "state": "done" if res.get("ok") else "failed",
                "model": backend,
                "workspace": "external",
            })
            posts.append({
                "key": f"fswarm:{tid}",
                "source": "fswarm",
                "seq": None,
                "from": mid,
                "from_label": f"{tid} ({backend})",
                "text": str(res.get("output") or res.get("error") or "")[:600],
                "at": run_ts,
            })

    review_runs = list_review_runs(limit=15)
    for rr in review_runs:
        rid = str(rr.get("id") or "rev")
        mid = f"reviewer:{rid}"
        members.append({
            "id": mid,
            "name": f"{rr.get('lens', 'review')}:{rid[-6:]}",
            "source": "reviewer",
            "state": str(rr.get("status") or "completed"),
            "model": str(rr.get("verdict") or ""),
            "workspace": "read-only",
        })
        posts.append({
            "key": f"reviewer:{rid}",
            "source": "reviewer",
            "seq": None,
            "from": mid,
            "from_label": f"{rr.get('lens', 'review')} ({rr.get('verdict') or rr.get('status')})",
            "text": str(rr.get("output_preview") or f"Status: {rr.get('status')} / Verdict: {rr.get('verdict')}")[:600],
            "at": str(rr.get("updated_at") or rr.get("started_at") or ""),
        })

    member_by_name = {m["name"].lower(): m["id"] for m in members}
    edges: dict[tuple[str, str], int] = {}
    for post in posts:
        mentions = _MENTION_RE.findall(str(post.get("text") or ""))
        targets: list[str] = []
        to_all = False
        for m in mentions:
            low = m.lower()
            if low == "all":
                to_all = True
            elif low in member_by_name and member_by_name[low] != post["from"]:
                targets.append(member_by_name[low])
        post["to"] = sorted(set(targets))
        post["to_all"] = to_all
        for tgt in post["to"]:
            edges[(post["from"], tgt)] = edges.get((post["from"], tgt), 0) + 1

    posts.sort(key=lambda p: (str(p.get("at") or ""), int(p.get("seq") or 0)))
    graph_edges = [{"from": k[0], "to": k[1], "count": v} for k, v in sorted(edges.items())]

    autopilot_state: dict[str, Any] = {"active": False}
    try:
        from autopilot_engine import get_autopilot_status

        autopilot_state = get_autopilot_status(cwd)
    except Exception:  # noqa: BLE001
        autopilot_state = {"active": False}

    return {
        "ok": True,
        "autopilot": autopilot_state,
        "active_swarm": {
            "conv_id": active_swarm["conv_id"],
            "goal_title": active_swarm["goal_title"],
            "goal_line": active_swarm["goal_line"],
            "updated_at": active_swarm["updated_at"],
        } if active_swarm else None,
        "members": members,
        "posts": posts[-120:],
        "graph": {
            "nodes": [{"id": m["id"], "label": m["name"], "source": m["source"], "state": m["state"]} for m in members],
            "edges": graph_edges,
        },
        "worktrees": list_worktrees(cwd),
        "review_runs": review_runs,
        "workspace": get_workspace_status(cwd),
        "project": get_project_status(cwd),
    }

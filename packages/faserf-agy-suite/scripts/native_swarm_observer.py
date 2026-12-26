"""Read-only native /swarm observer, chronological feed aggregator & interaction graph builder."""

from __future__ import annotations

import json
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
    roster_file = swarm_dir / "roster.json"
    if roster_file.is_file():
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
        except (OSError, ValueError):
            pass

    posts: list[dict[str, Any]] = []
    board_jsonl = swarm_dir / "board.jsonl"
    board_md = swarm_dir / "board.md"
    if board_jsonl.is_file():
        try:
            for seq, line in enumerate(board_jsonl.read_text(encoding="utf-8", errors="replace").splitlines()[-80:], start=1):
                if not line.strip():
                    continue
                obj = json.loads(line)
                if not isinstance(obj, dict):
                    continue
                sender = str(obj.get("from") or obj.get("agent") or "coordinator")
                text = str(obj.get("text") or obj.get("body") or "")[:2000]
                posts.append({
                    "key": f"native:{conv_dir.name}:{seq}",
                    "source": "native",
                    "seq": seq,
                    "from": f"native:{sender}",
                    "from_label": sender,
                    "text": text,
                    "at": str(obj.get("at") or obj.get("timestamp") or _iso_from_mtime(board_jsonl.stat().st_mtime)),
                })
        except (OSError, ValueError):
            pass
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
                    "text": m.group(3).strip()[:2000],
                    "at": m.group(1).strip() or mtime,
                })
        except OSError:
            pass

    if not members and posts:
        seen = {p["from_label"] for p in posts}
        members = [{"id": f"native:{n}", "name": n, "source": "native", "state": "waiting", "model": "", "workspace": "inherit"} for n in sorted(seen)]

    mtime = swarm_dir.stat().st_mtime
    return {
        "conv_id": conv_dir.name,
        "goal_title": str(plan_data.get("goalTitle") or plan_data.get("goal_title") or conv_dir.name),
        "goal_line": str(plan_data.get("goalLine") or plan_data.get("goal_line") or ""),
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

    return {
        "ok": True,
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

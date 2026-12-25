"""Official Swarm UI (`plan.json`) & Screenshot Timeline helpers for faserf-agy-suite."""

from __future__ import annotations

import json
import os
import re
from pathlib import Path
from typing import Any

_SAFE_CONV_ID_RE = re.compile(r"^[A-Za-z0-9._-]+$")
DEFAULT_MODEL_FALLBACK_LADDER: tuple[str, ...] = (
    "gemini-helium-high",
    "gemini-4-neon-medium",
    "gemini-4-hydrogen-low",
    "flash_lite",
)


def default_app_data_dir() -> Path:
    """Resolve the Antigravity CLI app data directory cross-platform."""
    env = os.environ.get("ANTIGRAVITY_APP_DATA_DIR") or os.environ.get("AGY_APP_DATA_DIR")
    if env:
        return Path(env).expanduser().resolve()
    return (Path.home() / ".gemini" / "antigravity-cli").resolve()


def _truncate_words(text: str, max_words: int) -> str:
    words = [w for w in str(text or "").strip().split() if w]
    return " ".join(words[:max_words])


def build_swarm_pane_plan(
    goal_title: str,
    goal_line: str,
    tasks: dict[str, str],
    threads: list[dict[str, Any]],
) -> dict[str, Any]:
    """Build and validate a Swarm UI Overview `plan.json` payload.

    Enforces official `swarm_pane` constraints:
    - `goal.title`: 4–8 words (padded minimally if shorter, capped at 8 words)
    - `goal.line`: at most 12 words
    - `threads`: 1–6 outcome groups, every task key assigned to a thread
    """
    clean_title = _truncate_words(goal_title, 8)
    title_words = clean_title.split()
    if len(title_words) < 4:
        clean_title = _truncate_words(f"{clean_title} Review And Verify", 8)
    clean_line = _truncate_words(goal_line, 12) or "Coordinate parallel workers, verify results, and report."

    clean_tasks: dict[str, str] = {
        str(k).strip(): str(v).strip()[:80]
        for k, v in (tasks or {}).items()
        if str(k).strip()
    }
    clean_threads: list[dict[str, Any]] = []
    assigned: set[str] = set()
    for idx, raw in enumerate((threads or [])[:6], start=1):
        t_tasks = [str(t).strip() for t in (raw.get("tasks") or []) if str(t).strip() in clean_tasks]
        if not t_tasks:
            continue
        assigned.update(t_tasks)
        clean_threads.append(
            {
                "id": str(raw.get("id") or f"t-{idx}").strip(),
                "title": str(raw.get("title") or f"Outcome {idx}").strip()[:48],
                "goal": _truncate_words(str(raw.get("goal") or "Deliver assigned outcome cleanly."), 16),
                "tasks": t_tasks,
            }
        )

    unassigned = [k for k in clean_tasks if k not in assigned]
    if unassigned:
        if len(clean_threads) < 6:
            clean_threads.append(
                {
                    "id": "t-general",
                    "title": "Execution & Verification",
                    "goal": "Complete remaining assigned tasks and verify.",
                    "tasks": unassigned,
                }
            )
        else:
            clean_threads[-1]["tasks"].extend(unassigned)

    if not clean_threads and clean_tasks:
        clean_threads.append(
            {
                "id": "t-main",
                "title": "Primary Execution",
                "goal": "Complete assigned tasks and verify outcome.",
                "tasks": list(clean_tasks.keys()),
            }
        )

    return {
        "goal": {"title": clean_title, "line": clean_line},
        "tasks": clean_tasks,
        "threads": clean_threads,
    }


def write_swarm_pane_plan(
    conv_id: str,
    plan: dict[str, Any],
    app_data_dir: Path | None = None,
) -> Path:
    """Atomically write `<appData>/brain/<conv_id>/.system_generated/swarm/plan.json`."""
    cid = str(conv_id or "").strip()
    if not cid or not _SAFE_CONV_ID_RE.match(cid):
        raise ValueError(f"Invalid conversation id for swarm plan.json: {cid!r}")

    base = (Path(app_data_dir).resolve() if app_data_dir else default_app_data_dir())
    target = base / "brain" / cid / ".system_generated" / "swarm" / "plan.json"
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_suffix(".json.tmp")
    tmp.write_text(json.dumps(plan, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    tmp.replace(target)
    try:
        target.chmod(0o644)
    except OSError as exc:
        _ = exc  # chmod is best-effort on filesystems without POSIX modes
    return target


def format_screenshot_line(
    abs_path: str | Path,
    summary: str,
    *,
    conv_id: str | None = None,
    app_data_dir: Path | None = None,
) -> str:
    """Validate and format a Swarm UI Screenshot Timeline line."""
    p = Path(abs_path)
    if not p.is_absolute():
        raise ValueError(f"Screenshot path must be absolute: {abs_path!r}")
    if conv_id:
        cid = str(conv_id).strip()
        if not _SAFE_CONV_ID_RE.match(cid):
            raise ValueError(f"Invalid conversation id: {cid!r}")
        base = (Path(app_data_dir).resolve() if app_data_dir else default_app_data_dir())
        allowed_root = (base / "brain" / cid).resolve()
        resolved = p.resolve()
        if allowed_root not in resolved.parents and resolved != allowed_root:
            raise ValueError(f"Screenshot path must be inside {allowed_root}: {resolved}")

    words = [w for w in str(summary or "").strip().split() if w]
    if not words:
        raise ValueError("Screenshot summary must not be empty.")
    if len(words) > 10:
        raise ValueError(f"Screenshot summary must be <= 10 words (got {len(words)}).")
    return f"Screenshot: {p} | {' '.join(words)}"


def screenshot_brief_instruction() -> str:
    """Return the standard brief snippet telling UI workers how to log screenshots."""
    return (
        "For visible UI changes, save full-window screenshots under your own "
        "<appData>/brain/<conversation-id>/ folder (same viewport & theme) and include: "
        "'Screenshot: <absolute path> | <what changed, <=10 words>'."
    )


def model_hotswap_spec(fallback_ladder: list[str] | tuple[str, ...] | None = None) -> dict[str, Any]:
    """Return Official Swarm model hot-swap metadata (switch instead of kill+add)."""
    ladder = list(fallback_ladder or DEFAULT_MODEL_FALLBACK_LADDER)
    return {
        "action": "model",
        "on_quota_or_capacity": "hotswap_never_kill",
        "fallback_ladder": ladder,
    }

"""Per-chat live mascot state store, settle logic, and tool-to-action mapper.

Inspired by SaadBelal/busy-agy (MIT) — adapted to pure Python for faserf-agy-suite hooks.
"""

from __future__ import annotations

import json
import logging
import os
import re
import time
from pathlib import Path
from typing import Any

logger = logging.getLogger("faserf_agy_suite.mascot_state")

VALID_ACTS: tuple[str, ...] = (
    "idle", "thinking", "deepthink", "coding", "writing", "reading",
    "searching", "browsing", "running", "testing", "debugging", "git",
    "installing", "deploying", "waiting", "swarm", "compacting", "sleeping",
    "coffee", "juggling", "music", "gaming", "party", "error", "done",
)
VALID_ACTS_SET = frozenset(VALID_ACTS)

VALID_HATS: tuple[str, ...] = (
    "seasonal_auto", "none", "propeller_cap", "cyber_visor", "dj_headphones",
    "wizard_hat", "pirate_bandana", "astronaut_helmet", "halo_crown",
    "pixel_shades", "royal_crown",
)
HAT_ALIASES: dict[str, str] = {
    "wizard": "wizard_hat",
    "pirate": "pirate_bandana",
    "crown": "royal_crown",
    "headphones": "dj_headphones",
    "halo": "halo_crown",
    "orbit": "halo_crown",
    "auto": "seasonal_auto",
}
VALID_HATS_SET = frozenset(VALID_HATS)

VALID_PERCHES: tuple[str, ...] = ("auto", "box", "above-queue", "top-right")
VALID_PERCHES_SET = frozenset(VALID_PERCHES)

TOOL_HOLD_MS = 1500
FINISH_MS = 10_000
MAX_STORED_CHATS = 20
MAX_SUMMARY_CHATS = 12


def _now_ms() -> int:
    return int(time.time() * 1000)


def normalize_hat(raw: Any) -> str:
    key = str(raw or "seasonal_auto").strip().lower()
    if key in VALID_HATS_SET:
        return key
    return HAT_ALIASES.get(key, "seasonal_auto")


def normalize_act(raw: Any) -> str:
    key = str(raw or "idle").strip().lower()
    return key if key in VALID_ACTS_SET else "idle"


def normalize_perch(raw: Any) -> str:
    key = str(raw or "auto").strip().lower()
    return key if key in VALID_PERCHES_SET else "auto"


def _clamp_int(val: Any, low: int, high: int) -> int:
    try:
        n = int(val)
    except (TypeError, ValueError):
        return low
    return max(low, min(high, n))


def resolve_state_path() -> Path:
    """Return path to mascot-state.json (honors FASERF_MASCOT_STATE override)."""
    override = os.environ.get("FASERF_MASCOT_STATE", "").strip()
    if override:
        return Path(override).expanduser().resolve()
    return Path.home() / ".gemini" / "faserf-agy-suite" / "mascot-state.json"


def atomic_write_text(target: Path, text: str) -> None:
    """Atomically write UTF-8 text via sibling temp file with brief retry on busy readers."""
    target.parent.mkdir(parents=True, exist_ok=True)
    tmp = target.with_name(f".{target.name}.{os.getpid()}.tmp")
    tmp.write_text(text, encoding="utf-8")
    for attempt in range(10):
        try:
            os.replace(tmp, target)
            return
        except OSError:
            if attempt >= 9:
                try:
                    tmp.unlink(missing_ok=True)
                except OSError as rm_exc:
                    logger.debug("Could not unlink temp file %s: %s", tmp, rm_exc)
                raise
            time.sleep(0.01)


def _read_raw_store(file_path: Path) -> dict[str, Any]:
    if not file_path.is_file():
        return {}
    try:
        parsed = json.loads(file_path.read_text(encoding="utf-8"))
        return parsed if isinstance(parsed, dict) else {}
    except (OSError, json.JSONDecodeError) as exc:
        logger.debug("Ignoring unreadable mascot state %s: %s", file_path, exc)
        return {}


def back_to_thinking(state: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
    """Return to 'thinking' once a recent tool's hold window expires."""
    now = _now_ms() if now_ms is None else now_ms
    think_after = int(state.get("thinkAfter") or 0)
    if not think_after or now < think_after:
        return state
    return {
        **state,
        "act": "thinking",
        "detail": "thinking in zero-G...",
        "toolName": "",
        "thinkAfter": 0,
        "seq": float(state.get("seq") or 0) + 0.5,
    }


def settle_state(state: dict[str, Any], now_ms: int | None = None) -> dict[str, Any]:
    """Transition expired tool hold -> thinking, and done/error -> idle after FINISH_MS."""
    now = _now_ms() if now_ms is None else now_ms
    current = back_to_thinking(state, now)
    updated_at = int(current.get("updatedAt") or 0)
    if current.get("act") in {"done", "error"} and now - updated_at >= FINISH_MS:
        return {**current, "act": "idle"}
    return current


def _summarize_chats(chats: dict[str, Any]) -> list[dict[str, Any]]:
    items = sorted(
        chats.items(),
        key=lambda kv: int((kv[1] or {}).get("updatedAt") or 0),
        reverse=True,
    )[:MAX_SUMMARY_CHATS]
    return [
        {
            "id": cid,
            "act": normalize_act((entry or {}).get("act")),
            "detail": str((entry or {}).get("detail") or ""),
            "subagentCount": _clamp_int((entry or {}).get("subagentCount"), 0, 5),
            "updatedAt": int((entry or {}).get("updatedAt") or 0),
        }
        for cid, entry in items
        if isinstance(entry, dict)
    ]


def _default_theme_prefs() -> tuple[str, str, bool]:
    try:
        from config_store import load_config

        theme_cfg = (load_config(include_env=False).get("modules") or {}).get("theme") or {}
        hat = normalize_hat(theme_cfg.get("mascot_hat", "seasonal_auto"))
        perch = normalize_perch(theme_cfg.get("mascot_perch", "auto"))
        glint = bool(theme_cfg.get("mascot_glint_eyes", True))
        return hat, perch, glint
    except Exception as exc:  # noqa: BLE001
        logger.debug("Using fallback mascot theme prefs: %s", exc)
        return "seasonal_auto", "auto", True


def read_mascot_state(conversation_id: str = "", *, apply_settle: bool = True) -> dict[str, Any]:
    """Read live mascot state scoped to a conversationId (or active conversation)."""
    store = _read_raw_store(resolve_state_path())
    chats = store.get("chats") if isinstance(store.get("chats"), dict) else {}
    target_id = str(conversation_id or store.get("activeConversationId") or "")
    entry = chats.get(target_id) if (target_id and isinstance(chats.get(target_id), dict)) else store
    def_hat, def_perch, def_glint = _default_theme_prefs()

    state: dict[str, Any] = {
        "act": normalize_act(entry.get("act", "idle")),
        "detail": str(entry.get("detail") or "ready"),
        "toolName": str(entry.get("toolName") or ""),
        "subagentCount": _clamp_int(entry.get("subagentCount"), 0, 5),
        "hat": normalize_hat(store.get("hat", def_hat)),
        "perch": normalize_perch(store.get("perch", def_perch)),
        "glintEyes": bool(store["glintEyes"]) if "glintEyes" in store else def_glint,
        "updatedAt": int(entry.get("updatedAt") or store.get("updatedAt") or _now_ms()),
        "seq": entry.get("seq") or store.get("seq") or 0,
        "conversationId": target_id,
        "activeConversationId": str(store.get("activeConversationId") or target_id),
        "chats": _summarize_chats(chats),
        "thinkAfter": int(entry.get("thinkAfter") or 0),
    }
    return back_to_thinking(state) if apply_settle else state


def write_mascot_state(
    patch: dict[str, Any],
    conversation_id: str = "",
    *,
    trigger_swap: bool = True,
) -> dict[str, Any]:
    """Merge patch into mascot-state.json with per-chat isolation and optional live swap."""
    state_path = resolve_state_path()
    store = _read_raw_store(state_path)
    chats: dict[str, Any] = dict(store["chats"]) if isinstance(store.get("chats"), dict) else {}
    target_id = str(conversation_id or patch.get("conversationId") or store.get("activeConversationId") or "")
    prev_chat = chats.get(target_id) if (target_id and isinstance(chats.get(target_id), dict)) else store
    def_hat, def_perch, def_glint = _default_theme_prefs()

    next_act = normalize_act(patch["act"]) if "act" in patch else normalize_act(prev_chat.get("act", "idle"))
    next_hat = normalize_hat(patch["hat"]) if "hat" in patch else normalize_hat(store.get("hat", def_hat))
    next_perch = normalize_perch(patch["perch"]) if "perch" in patch else normalize_perch(store.get("perch", def_perch))
    next_glint = bool(patch["glintEyes"]) if "glintEyes" in patch else (
        bool(store["glintEyes"]) if "glintEyes" in store else def_glint
    )
    next_sub = _clamp_int(patch["subagentCount"], 0, 5) if "subagentCount" in patch else _clamp_int(prev_chat.get("subagentCount"), 0, 5)
    next_detail = str(patch["detail"]) if "detail" in patch else str(prev_chat.get("detail") or "ready")
    next_tool = str(patch["toolName"]) if "toolName" in patch else str(prev_chat.get("toolName") or "")
    now = _now_ms()
    next_seq = int(store.get("seq") or 0) + 1
    think_after = int(patch.get("thinkAfter") or 0)

    if target_id:
        chats[target_id] = {
            "act": next_act,
            "detail": next_detail,
            "toolName": next_tool,
            "subagentCount": next_sub,
            "updatedAt": now,
            "seq": next_seq,
            "thinkAfter": think_after,
        }
        if len(chats) > MAX_STORED_CHATS:
            keep = sorted(chats, key=lambda k: int((chats[k] or {}).get("updatedAt") or 0), reverse=True)[:MAX_STORED_CHATS]
            chats = {k: chats[k] for k in keep}

    next_store = {
        "act": next_act,
        "detail": next_detail,
        "toolName": next_tool,
        "subagentCount": next_sub,
        "hat": next_hat,
        "perch": next_perch,
        "glintEyes": next_glint,
        "activeConversationId": target_id or str(store.get("activeConversationId") or ""),
        "chats": chats,
        "updatedAt": now,
        "seq": next_seq,
        "thinkAfter": think_after,
    }
    atomic_write_text(state_path, json.dumps(next_store, indent=2) + "\n")
    result = read_mascot_state(target_id)

    if trigger_swap and os.environ.get("FASERF_MASCOT_SKIP_SVG") != "1":
        try:
            from mascot_wallpaper import maybe_swap_from_hook

            maybe_swap_from_hook(result, state_path)
        except Exception as exc:  # noqa: BLE001
            logger.debug("Skipping live mascot wallpaper swap: %s", exc)
    return result


def map_tool_to_action(tool_name: str = "", args: dict[str, Any] | None = None) -> dict[str, Any]:
    """Map an Antigravity tool call and optional args to one of the 25 mascot activities."""
    t = str(tool_name or "").lower()
    raw_args = args if isinstance(args, dict) else {}
    cmd = str(raw_args.get("CommandLine") or raw_args.get("command") or "").lower()
    if not t:
        return {"act": "thinking", "detail": "thinking..."}
    if re.search(r"(subagent|swarm|workflow|agent)", t):
        return {"act": "swarm", "detail": f"delegating via {tool_name}", "bumpSubagent": True}
    if re.search(r"(compact|summariz)", t):
        return {"act": "compacting", "detail": f"compacting via {tool_name}"}
    if re.search(r"(write_file|create_file|new_file)", t):
        return {"act": "writing", "detail": f"creating with {tool_name}"}
    if re.search(r"(edit|write|apply_edits|patch|format)", t):
        return {"act": "coding", "detail": f"editing with {tool_name}"}
    if re.search(r"(read|view|outline|slices|cat|inspect)", t):
        return {"act": "reading", "detail": f"reading with {tool_name}"}
    if re.search(r"(search_web|browser|fetch|url|http|web)", t):
        return {"act": "browsing", "detail": f"browsing via {tool_name}"}
    if re.search(r"(search|grep|find|glob|docs)", t):
        return {"act": "searching", "detail": f"searching via {tool_name}"}
    if re.search(r"(test|jest|vitest|pytest|mocha)", t) or re.search(r"(test|pytest|vitest|jest|mocha|spec)", cmd):
        return {"act": "testing", "detail": "running tests"}
    if re.search(r"(git\s+push|deploy|publish|release)", cmd):
        return {"act": "deploying", "detail": "deploying / pushing"}
    if re.search(r"(^|\s|;)git\s+", cmd):
        return {"act": "git", "detail": "running git"}
    if re.search(r"(npm\s+(i|install)|pnpm\s+(i|add)|yarn\s+add|pip\s+install|cargo\s+add|brew\s+install)", cmd):
        return {"act": "installing", "detail": "installing packages"}
    if re.search(r"(debug|lint|eslint|ruff|tsc|typecheck|clippy|mypy)", t) or re.search(r"(debug|lint|eslint|ruff|tsc|typecheck|clippy|mypy)", cmd):
        return {"act": "debugging", "detail": "debugging / linting"}
    if re.search(r"(command|shell|bash|exec|run_checks|build|terminal)", t):
        return {"act": "running", "detail": f"running {tool_name}"}
    return {"act": "coding", "detail": f"using {tool_name}"}

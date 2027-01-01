"""MCP tool schemas & handlers for the live Cyber-Orb mascot (keeps mcp_server.py <= 500L)."""

from __future__ import annotations

import json
from typing import Any

from config_store import load_config, save_config
from mascot_state import (
    VALID_ACTS,
    VALID_HATS,
    VALID_PERCHES,
    normalize_act,
    normalize_hat,
    normalize_perch,
    read_mascot_state,
    write_mascot_state,
)
from mascot_wallpaper import resolve_live_svg_root

MASCOT_MCP_TOOLS: list[dict[str, Any]] = [
    {
        "name": "suite_mascot_state",
        "description": "Read current live Cyber-Orb mascot state (activity, hat, perch, eye glint, subagent count, active target).",
        "inputSchema": {
            "type": "object",
            "properties": {"conversationId": {"type": "string"}},
        },
        "_meta": {"ui": {"visibility": ["model", "app"]}},
    },
    {
        "name": "suite_mascot_set",
        "description": "Update live Cyber-Orb mascot wardrobe (hat, perch position, eye glint, live_mascot toggle).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "hat": {"type": "string", "enum": list(VALID_HATS)},
                "perch": {"type": "string", "enum": list(VALID_PERCHES)},
                "glintEyes": {"type": "boolean"},
                "live_mascot": {"type": "boolean"},
                "conversationId": {"type": "string"},
            },
        },
        "_meta": {"ui": {"visibility": ["model", "app"]}},
    },
    {
        "name": "suite_mascot_action",
        "description": "Trigger one of the 25 Cyber-Orb mascot activity animations (with optional detail and subagent count 0-5).",
        "inputSchema": {
            "type": "object",
            "properties": {
                "act": {"type": "string", "enum": list(VALID_ACTS)},
                "detail": {"type": "string"},
                "subagentCount": {"type": "integer", "minimum": 0, "maximum": 5},
                "conversationId": {"type": "string"},
            },
            "required": ["act"],
        },
        "_meta": {"ui": {"visibility": ["model", "app"]}},
    },
]


def _enrich_state(state: dict[str, Any]) -> dict[str, Any]:
    live_root = resolve_live_svg_root()
    theme_cfg = (load_config().get("modules") or {}).get("theme") or {}
    return {
        **state,
        "live_mascot": bool(theme_cfg.get("live_mascot", True)),
        "live_root_active": live_root is not None,
    }


def handle_mascot_mcp_tool(name: str, args: dict[str, Any]) -> dict[str, Any] | None:
    """Handle mascot MCP tools; return None if tool name is unrelated."""
    conv_id = str(args.get("conversationId") or "")

    if name == "suite_mascot_state":
        st = _enrich_state(read_mascot_state(conv_id))
        return {"content": [{"type": "text", "text": json.dumps(st)}], "structuredContent": st}

    if name == "suite_mascot_set":
        patch: dict[str, Any] = {}
        cfg_changed = False
        cfg = load_config(include_env=False)
        theme_cfg = cfg.setdefault("modules", {}).setdefault("theme", {})

        if "hat" in args and args["hat"] is not None:
            hat = normalize_hat(args["hat"])
            patch["hat"] = hat
            theme_cfg["mascot_hat"] = hat
            cfg_changed = True
        if "perch" in args and args["perch"] is not None:
            perch = normalize_perch(args["perch"])
            patch["perch"] = perch
            theme_cfg["mascot_perch"] = perch
            cfg_changed = True
        if "glintEyes" in args and args["glintEyes"] is not None:
            glint = bool(args["glintEyes"])
            patch["glintEyes"] = glint
            theme_cfg["mascot_glint_eyes"] = glint
            cfg_changed = True
        if "live_mascot" in args and args["live_mascot"] is not None:
            theme_cfg["live_mascot"] = bool(args["live_mascot"])
            cfg_changed = True
        if cfg_changed:
            save_config(cfg)

        st = _enrich_state(write_mascot_state(patch, conv_id) if patch else read_mascot_state(conv_id))
        msg = f"Mascot updated (act={st['act']}, hat={st['hat']}, perch={st['perch']}, glint={st['glintEyes']}, live={st['live_mascot']})."
        return {"content": [{"type": "text", "text": msg}], "structuredContent": st}

    if name == "suite_mascot_action":
        patch = {"act": normalize_act(args.get("act"))}
        if "detail" in args and args["detail"] is not None:
            patch["detail"] = str(args["detail"])
        if "subagentCount" in args and args["subagentCount"] is not None:
            patch["subagentCount"] = args["subagentCount"]
        st = _enrich_state(write_mascot_state(patch, conv_id))
        msg = f"Mascot set to {st['act']} ({st['detail']})."
        return {"content": [{"type": "text", "text": msg}], "structuredContent": st}

    return None

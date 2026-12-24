"""Lightweight Streamable HTTP client for the centralized MCPHub ($smart) gateway."""

from __future__ import annotations

import json
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config


def call_mcphub_tool(
    tool_name: str,
    arguments: dict[str, Any] | None = None,
    *,
    timeout_s: int = 30,
) -> dict[str, Any]:
    """Invoke a tool on the configured MCPHub gateway via JSON-RPC 2.0."""
    cfg = load_config()
    url = str(cfg.get("services", {}).get("mcphub_url") or "").strip()
    token = get_service_token("mcphub")
    if not url:
        return {"ok": False, "error": "MCPHub URL is not configured (set in Settings UI or MCPHUB_URL)."}
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
        "User-Agent": "faserf-agy-suite/1.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    body = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "tools/call",
        "params": {"name": tool_name, "arguments": arguments or {}},
    }
    req = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"), headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
        # Handle SSE-framed JSON-RPC responses if returned by Streamable HTTP gateway
        for line in reversed(raw.splitlines()):
            if line.startswith("data:"):
                raw = line[5:].strip()
                break
        parsed = json.loads(raw)
        if "error" in parsed:
            return {"ok": False, "error": parsed["error"]}
        return {"ok": True, "result": parsed.get("result")}
    except (urllib.error.URLError, TimeoutError, OSError, json.JSONDecodeError) as exc:
        return {"ok": False, "error": str(exc)}

"""Streamable HTTP JSON-RPC 2.0 client for the centralized MCPHub ($smart) gateway."""

from __future__ import annotations

import itertools
import json
import threading
import time
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config

_SESSION_LOCK = threading.Lock()
_REQ_COUNTER = itertools.count(2)
_INIT_LOCKS: dict[str, threading.Lock] = {}
_SESSIONS: dict[str, tuple[str, float]] = {}
_SESSION_TTL_S = 600.0
_PROTOCOL_VERSION = "2025-11-25"


def _next_req_id() -> int:
    with _SESSION_LOCK:
        return next(_REQ_COUNTER)


def _get_init_lock(url: str) -> threading.Lock:
    with _SESSION_LOCK:
        lock = _INIT_LOCKS.get(url)
        if lock is None:
            lock = threading.Lock()
            _INIT_LOCKS[url] = lock
        return lock


def _parse_mcp_response(raw: str) -> dict[str, Any]:
    """Parse SSE-framed or plain JSON MCP response payload."""
    text = raw.strip()
    if not text:
        return {}
    for line in reversed(text.splitlines()):
        stripped = line.strip()
        if stripped.startswith("data:"):
            candidate = stripped[5:].strip()
            if candidate:
                return json.loads(candidate)
    return json.loads(text)


def _post_json(
    url: str,
    body: dict[str, Any],
    *,
    token: str = "",
    session_id: str = "",
    timeout_s: int = 30,
) -> tuple[int, dict[str, str], str]:
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
        "User-Agent": "faserf-agy-suite/1.4.0",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    if session_id:
        headers["Mcp-Session-Id"] = session_id
    req = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"), headers=headers, method="POST")
    try:
        with urllib.request.urlopen(req, timeout=timeout_s) as resp:
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            return resp.status, resp_headers, resp.read().decode("utf-8", errors="replace")
    except urllib.error.HTTPError as exc:
        resp_headers = {k.lower(): v for k, v in (exc.headers.items() if exc.headers else ())}
        err_body = exc.read().decode("utf-8", errors="replace") if exc.fp else str(exc)
        return exc.code, resp_headers, err_body


def _invalidate_session(url: str, expected_sid: str | None = None) -> None:
    with _SESSION_LOCK:
        if expected_sid is None:
            _SESSIONS.pop(url, None)
            return
        cached = _SESSIONS.get(url)
        if cached and cached[0] == expected_sid:
            _SESSIONS.pop(url, None)


def _ensure_session(url: str, token: str, timeout_s: int) -> str:
    now = time.monotonic()
    with _SESSION_LOCK:
        cached = _SESSIONS.get(url)
        if cached and (now - cached[1]) < _SESSION_TTL_S:
            return cached[0]

    with _get_init_lock(url):
        now = time.monotonic()
        with _SESSION_LOCK:
            cached = _SESSIONS.get(url)
            if cached and (now - cached[1]) < _SESSION_TTL_S:
                return cached[0]

        init_body = {
            "jsonrpc": "2.0",
            "id": 1,
            "method": "initialize",
            "params": {
                "protocolVersion": _PROTOCOL_VERSION,
                "capabilities": {},
                "clientInfo": {"name": "faserf-agy-suite", "version": "1.4.0"},
            },
        }
        code, hdrs, raw = _post_json(url, init_body, token=token, timeout_s=min(timeout_s, 15))
        if code == 0 or code >= 400:
            raise RuntimeError(f"MCPHub initialize HTTP {code}: {raw[:200]}")
        sid = hdrs.get("mcp-session-id", "").strip()
        if not sid:
            return ""
        _post_json(
            url,
            {"jsonrpc": "2.0", "method": "notifications/initialized"},
            token=token,
            session_id=sid,
            timeout_s=min(timeout_s, 10),
        )
        with _SESSION_LOCK:
            _SESSIONS[url] = (sid, time.monotonic())
        return sid


def call_mcphub_tool(
    tool_name: str,
    arguments: dict[str, Any] | None = None,
    *,
    timeout_s: int = 30,
) -> dict[str, Any]:
    """Invoke a tool on the configured MCPHub gateway with cached Streamable HTTP session."""
    cfg = load_config()
    url = str(cfg.get("services", {}).get("mcphub_url") or "").strip()
    token = get_service_token("mcphub")
    if not url:
        return {"ok": False, "error": "MCPHub URL is not configured (set in Settings UI or MCPHUB_URL)."}

    body = {
        "jsonrpc": "2.0",
        "id": _next_req_id(),
        "method": "tools/call",
        "params": {"name": tool_name, "arguments": arguments or {}},
    }
    deadline = time.monotonic() + max(5, int(timeout_s))
    for attempt in range(2):
        rem = int(deadline - time.monotonic())
        if rem < 2:
            return {"ok": False, "error": f"MCPHub deadline exceeded ({timeout_s}s) before attempt {attempt + 1}."}
        sid = ""
        try:
            sid = _ensure_session(url, token, rem)
            rem = max(1, int(deadline - time.monotonic()))
            code, _hdrs, raw = _post_json(url, body, token=token, session_id=sid, timeout_s=rem)
            if code in (400, 404) and attempt == 0 and (deadline - time.monotonic()) >= 4:
                _invalidate_session(url, sid)
                continue
            if code >= 400:
                return {"ok": False, "error": f"MCPHub HTTP {code}: {raw[:240]}"}
            parsed = _parse_mcp_response(raw)
            if "error" in parsed:
                return {"ok": False, "error": parsed["error"]}
            result = parsed.get("result")
            if isinstance(result, dict) and result.get("isError"):
                return {"ok": False, "error": result}
            return {"ok": True, "result": result}
        except (TimeoutError, OSError, urllib.error.URLError, json.JSONDecodeError, RuntimeError) as exc:
            is_timeout = isinstance(exc, TimeoutError) or "timed out" in str(exc).lower()
            if attempt == 0 and not is_timeout and (deadline - time.monotonic()) >= 4:
                if sid:
                    _invalidate_session(url, sid)
                continue
            return {"ok": False, "error": str(exc)}
    return {"ok": False, "error": "MCPHub request failed after session retry."}

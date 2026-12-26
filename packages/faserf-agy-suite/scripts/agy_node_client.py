"""Multi-node Antigravity Headless HTTP client (sync + async helpers, zero hardcoded hosts)."""

from __future__ import annotations

import asyncio
import json
import logging
import os
import urllib.error
import urllib.parse
import urllib.request
from typing import Any

from config_store import load_config

logger = logging.getLogger("faserf_agy_suite.agy_node_client")


def load_agy_nodes() -> list[dict[str, Any]]:
    """Discover AGY Headless nodes from config.services.agy_nodes, AGY_NODES_JSON, or AGY_HEADLESS_URL."""
    nodes: list[dict[str, Any]] = []
    seen: set[str] = set()

    def _add(item: dict[str, Any]) -> None:
        url = str(item.get("url") or "").strip().rstrip("/")
        name = str(item.get("name") or url).strip()
        if not url or not name or name in seen:
            return
        seen.add(name)
        token_env = str(item.get("token_env") or "AGY_API_TOKEN").strip()
        token = str(item.get("token") or os.environ.get(token_env) or os.environ.get("AGY_API_TOKEN") or "").strip()
        nodes.append({
            "name": name,
            "url": url,
            "token_env": token_env,
            "token": token,
            "role": str(item.get("role") or "worker").strip(),
            "wake_tool": str(item.get("wake_tool") or "").strip(),
            "require_approval": bool(item.get("require_approval", False)),
        })

    cfg_nodes = load_config().get("services", {}).get("agy_nodes") or []
    if isinstance(cfg_nodes, list):
        for entry in cfg_nodes:
            if isinstance(entry, dict):
                _add(entry)

    raw_json = os.environ.get("AGY_NODES_JSON", "").strip()
    if raw_json:
        try:
            parsed = json.loads(raw_json)
            if isinstance(parsed, list):
                for entry in parsed:
                    if isinstance(entry, dict):
                        _add(entry)
        except json.JSONDecodeError as exc:
            logger.warning("Ignoring invalid AGY_NODES_JSON: %s", exc)

    single_url = os.environ.get("AGY_HEADLESS_URL", "").strip()
    if single_url:
        _add({
            "name": os.environ.get("AGY_HEADLESS_NAME", "primary").strip() or "primary",
            "url": single_url,
            "token_env": "AGY_API_TOKEN",
            "role": "primary",
        })
    return nodes


def resolve_agy_node(node: str | None = None) -> dict[str, Any]:
    """Resolve a node by name (or first configured node when omitted)."""
    nodes = load_agy_nodes()
    if not nodes:
        raise RuntimeError("No AGY Headless nodes configured (set services.agy_nodes or AGY_NODES_JSON).")
    if not node:
        return nodes[0]
    needle = node.strip().lower()
    for item in nodes:
        if item["name"].lower() == needle or needle in item["name"].lower():
            return item
    raise RuntimeError(f"Unknown AGY node: {node!r} (available: {', '.join(n['name'] for n in nodes)})")


def _http_json(
    node_cfg: dict[str, Any],
    path: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    timeout: float = 15.0,
) -> dict[str, Any]:
    url = f"{node_cfg['url'].rstrip('/')}{path}"
    headers = {"Accept": "application/json"}
    token = str(node_cfg.get("token") or "").strip()
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data: bytes | None = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            body = json.loads(raw) if raw.strip() else {}
            if isinstance(body, dict):
                return {"ok": True, "node": node_cfg["name"], "status_code": resp.status, **body}
            return {"ok": True, "node": node_cfg["name"], "status_code": resp.status, "data": body}
    except urllib.error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        return {
            "ok": False,
            "node": node_cfg["name"],
            "status_code": exc.code,
            "error": raw[:280] or f"HTTP {exc.code}",
        }
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return {"ok": False, "node": node_cfg["name"], "status_code": 0, "error": str(exc)}


def get_status(node: str | None = None, *, timeout: float = 10.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/api/status", timeout=timeout)


def get_health(node: str | None = None, *, timeout: float = 8.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/health", timeout=timeout)


def list_sessions(node: str | None = None, *, timeout: float = 12.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/api/sessions", timeout=timeout)


def list_permissions(node: str | None = None, *, timeout: float = 10.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/api/permissions", timeout=timeout)


def respond_permission(
    node: str | None,
    request_id: str,
    decision: str,
    *,
    answer: str | None = None,
    timeout: float = 15.0,
) -> dict[str, Any]:
    clean_req = urllib.parse.quote(str(request_id).strip(), safe="")
    body: dict[str, Any] = {"decision": decision}
    if answer is not None:
        body["answer"] = answer
    return _http_json(
        resolve_agy_node(node),
        f"/api/permissions/{clean_req}/respond",
        method="POST",
        payload=body,
        timeout=timeout,
    )


def run_prompt(
    node: str | None,
    prompt: str,
    *,
    session_id: str | None = None,
    timeout: float = 30.0,
) -> dict[str, Any]:
    payload: dict[str, Any] = {"prompt": prompt}
    if session_id:
        payload["session_id"] = session_id
    return _http_json(resolve_agy_node(node), "/api/sdk/run", method="POST", payload=payload, timeout=timeout)


def list_accounts_quotas(node: str | None = None, *, timeout: float = 12.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/api/accounts/quotas", timeout=timeout)


def switch_account(node: str | None, email: str, *, timeout: float = 15.0) -> dict[str, Any]:
    return _http_json(
        resolve_agy_node(node),
        "/api/accounts/switch",
        method="POST",
        payload={"email": email},
        timeout=timeout,
    )


def rotate_account(node: str | None = None, *, timeout: float = 15.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/api/accounts/rotate", method="POST", payload={}, timeout=timeout)


def pin_account(node: str | None, email: str, *, timeout: float = 15.0) -> dict[str, Any]:
    return _http_json(
        resolve_agy_node(node),
        "/api/accounts/pin",
        method="POST",
        payload={"email": email},
        timeout=timeout,
    )


def quotanap_status(node: str | None = None, *, timeout: float = 10.0) -> dict[str, Any]:
    return _http_json(resolve_agy_node(node), "/api/quotanap/status", timeout=timeout)


def quotanap_action(node: str | None, action: str, *, timeout: float = 15.0) -> dict[str, Any]:
    clean = str(action).strip().lower()
    if clean not in {"start", "stop", "pause", "resume", "status", "check"}:
        return {"ok": False, "error": f"Invalid QuotaNap action: {action!r}"}
    if clean == "status":
        return quotanap_status(node, timeout=timeout)
    return _http_json(resolve_agy_node(node), f"/api/quotanap/{clean}", method="POST", payload={}, timeout=timeout)


def resume_session(node: str | None = None, *, session_id: str | None = None, timeout: float = 20.0) -> dict[str, Any]:
    payload: dict[str, Any] = {"session_id": session_id} if session_id else {}
    return _http_json(resolve_agy_node(node), "/resume", method="POST", payload=payload, timeout=timeout)


def recovery_action(node: str | None, action: str, *, timeout: float = 20.0) -> dict[str, Any]:
    return _http_json(
        resolve_agy_node(node),
        "/api/recovery/action",
        method="POST",
        payload={"action": action},
        timeout=timeout,
    )


def wake_node(node: str) -> dict[str, Any]:
    """Wake a sleeping AGY node via configured MCPHub wake_tool (respects require_approval)."""
    cfg = resolve_agy_node(node)
    if cfg.get("require_approval"):
        return {"ok": False, "node": cfg["name"], "error": "approval_required", "require_approval": True}
    wake_tool = str(cfg.get("wake_tool") or "").strip()
    if not wake_tool:
        return {"ok": False, "node": cfg["name"], "error": "No wake_tool configured for this node."}
    from mcphub_proxy import call_mcphub_tool

    return call_mcphub_tool(wake_tool, {}, timeout_s=20)


def stop_node(node: str, *, timeout: float = 15.0) -> dict[str, Any]:
    """Ask an AGY node to pause/hibernate safely (respects require_approval)."""
    cfg = resolve_agy_node(node)
    if cfg.get("require_approval"):
        return {"ok": False, "node": cfg["name"], "error": "approval_required", "require_approval": True}
    return _http_json(cfg, "/api/recovery/action", method="POST", payload={"action": "sleep"}, timeout=timeout)


def all_nodes_status(*, timeout: float = 8.0) -> list[dict[str, Any]]:
    """Fetch status across every configured AGY node."""
    results: list[dict[str, Any]] = []
    for cfg in load_agy_nodes():
        st = _http_json(cfg, "/api/status", timeout=timeout)
        st["role"] = cfg["role"]
        st["require_approval"] = cfg["require_approval"]
        results.append(st)
    return results


async def aget_status(node: str | None = None, *, timeout: float = 10.0) -> dict[str, Any]:
    return await asyncio.to_thread(get_status, node, timeout=timeout)


async def alist_permissions(node: str | None = None, *, timeout: float = 10.0) -> dict[str, Any]:
    return await asyncio.to_thread(list_permissions, node, timeout=timeout)


async def arespond_permission(
    node: str | None,
    request_id: str,
    decision: str,
    *,
    answer: str | None = None,
) -> dict[str, Any]:
    return await asyncio.to_thread(respond_permission, node, request_id, decision, answer=answer)


async def aall_nodes_status(*, timeout: float = 8.0) -> list[dict[str, Any]]:
    return await asyncio.to_thread(all_nodes_status, timeout=timeout)

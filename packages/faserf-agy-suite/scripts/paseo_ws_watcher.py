"""Persistent multi-node Paseo WebSocket watcher for Hermes Agent."""

from __future__ import annotations

import asyncio
import json
import logging
import os
from collections.abc import Awaitable, Callable
from typing import Any

from config_store import load_config

logger = logging.getLogger("faserf_agy_suite.paseo_ws_watcher")

SUBSCRIPTION_EVENTS: tuple[str, ...] = (
    "agent_attention_required",
    "agent_permission_request",
    "agent_permission_resolved",
    "terminal_attention_required",
    "hub.execution.agent.update",
)


def _to_ws_url(url: str) -> str:
    clean = url.strip().rstrip("/")
    if clean.startswith(("ws://", "wss://")):
        return clean if clean.endswith("/ws") else f"{clean}/ws"
    if clean.startswith("https://"):
        return f"wss://{clean[8:]}/ws"
    if clean.startswith("http://"):
        return f"ws://{clean[7:]}/ws"
    return clean


def discover_paseo_ws_nodes() -> list[dict[str, str]]:
    """Build list of Paseo WS targets from env or config.json (zero hardcoded private hosts)."""
    nodes: list[dict[str, str]] = []
    seen: set[str] = set()

    def _add(name: str, url: str, password: str) -> None:
        ws = _to_ws_url(url)
        if not ws or ws in seen:
            return
        seen.add(ws)
        nodes.append({"name": name, "ws_url": ws, "password": password})

    default_pw = os.environ.get("PASEO_PASSWORD", "").strip() or os.environ.get("PASEO_TOKEN", "").strip()
    raw_json = os.environ.get("PASEO_WS_NODES_JSON", "").strip()
    if raw_json:
        try:
            parsed = json.loads(raw_json)
            if isinstance(parsed, list):
                for item in parsed:
                    if isinstance(item, dict) and item.get("url"):
                        pw_env = str(item.get("password_env") or "PASEO_PASSWORD")
                        _add(
                            str(item.get("name") or "paseo"),
                            str(item["url"]),
                            str(item.get("password") or os.environ.get(pw_env, default_pw)),
                        )
        except json.JSONDecodeError as exc:
            logger.warning("Ignoring invalid PASEO_WS_NODES_JSON: %s", exc)

    primary = os.environ.get("PASEO_WS_URL", "").strip() or os.environ.get("PASEO_URL", "").strip() or str(
        load_config().get("services", {}).get("paseo_url") or ""
    ).strip()
    if primary:
        _add("primary", primary, default_pw)
    return nodes


def normalize_paseo_event(node_name: str, data: dict[str, Any]) -> dict[str, Any] | None:
    """Normalize a raw Paseo WS frame into a structured event dict (or None if irrelevant)."""
    msg = data.get("message") if data.get("type") == "session" else data
    if not isinstance(msg, dict):
        return None
    msg_type = str(msg.get("type") or "")
    payload = msg.get("payload") if isinstance(msg.get("payload"), dict) else {}

    if msg_type == "agent_permission_request":
        perm = payload.get("permission") if isinstance(payload.get("permission"), dict) else payload
        aid = str(payload.get("agentId") or perm.get("agentId") or "")
        req_id = str(perm.get("requestId") or perm.get("id") or "")
        tool = str(perm.get("name") or perm.get("tool") or "permission")
        args = json.dumps(perm.get("input") or perm.get("args") or {}, ensure_ascii=False)[:600]
        return {
            "event": "permission_request",
            "node": node_name,
            "agent_id": aid,
            "request_id": req_id,
            "title": f"Paseo permission: {tool}",
            "prompt": f"{tool}: {args}" if args and args != "{}" else f"Approve {tool} for agent {aid[:12]}?",
            "payload": payload,
        }

    if msg_type == "agent_permission_resolved":
        return {
            "event": "permission_resolved",
            "node": node_name,
            "agent_id": str(payload.get("agentId") or ""),
            "request_id": str(payload.get("requestId") or ""),
            "payload": payload,
        }

    if msg_type in {"agent_attention_required", "terminal_attention_required"}:
        notif = payload.get("notification") if isinstance(payload.get("notification"), dict) else {}
        ndata = notif.get("data") if isinstance(notif.get("data"), dict) else {}
        reason = str(payload.get("reason") or ndata.get("reason") or "attention")
        aid = str(payload.get("agentId") or ndata.get("agentId") or "")
        if reason == "finished":
            kind = "agent_completed"
        elif reason == "error":
            kind = "agent_failed"
        elif reason == "permission":
            kind = "permission_request"
        else:
            kind = "terminal_attention" if msg_type == "terminal_attention_required" else "agent_attention"
        return {
            "event": kind,
            "node": node_name,
            "agent_id": aid,
            "request_id": str(payload.get("requestId") or ndata.get("requestId") or ""),
            "title": str(notif.get("title") or payload.get("agentName") or f"Paseo {reason}"),
            "prompt": str(notif.get("body") or payload.get("prompt") or reason),
            "payload": payload,
        }
    return None


class PaseoWsWatcher:
    """Async persistent multi-node WS watcher with exponential backoff."""

    def __init__(self, on_event: Callable[[dict[str, Any]], Awaitable[None]]) -> None:
        self._on_event = on_event
        self._running = False

    def stop(self) -> None:
        self._running = False

    async def run_forever(self) -> None:
        try:
            import aiohttp
        except ImportError:
            logger.warning("aiohttp unavailable; Paseo WS watcher disabled.")
            return
        nodes = discover_paseo_ws_nodes()
        if not nodes:
            logger.info("No Paseo WS nodes configured; watcher idle.")
            return
        self._running = True
        tasks = [
            asyncio.create_task(self._watch_node(aiohttp, node), name=f"paseo-ws-{node['name']}")
            for node in nodes
        ]
        try:
            await asyncio.gather(*tasks)
        except asyncio.CancelledError:
            self._running = False
            for t in tasks:
                t.cancel()
            await asyncio.gather(*tasks, return_exceptions=True)
            raise

    async def _watch_node(self, aiohttp: Any, node: dict[str, str]) -> None:
        backoff = 5.0
        while self._running:
            try:
                async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=None, connect=8)) as session:
                    async with session.ws_connect(
                        node["ws_url"],
                        heartbeat=25,
                        timeout=aiohttp.ClientWSTimeout(ws_receive=60, ws_close=5),
                    ) as ws:
                        backoff = 5.0
                        await ws.send_json({
                            "type": "hello",
                            "clientId": f"faserf-agy-suite-{node['name']}",
                            "clientType": "hub",
                            "protocolVersion": 1,
                            "auth": {"kind": "password", "password": node["password"]},
                        })
                        await ws.receive_json(timeout=8)
                        await ws.send_json({
                            "type": "session",
                            "message": {
                                "type": "session.events.set_subscription.request",
                                "requestId": f"sub-{node['name']}",
                                "events": list(SUBSCRIPTION_EVENTS),
                                "notifications": True,
                            },
                        })
                        async for msg in ws:
                            if not self._running:
                                break
                            if msg.type != aiohttp.WSMsgType.TEXT:
                                if msg.type in (aiohttp.WSMsgType.CLOSED, aiohttp.WSMsgType.ERROR):
                                    break
                                continue
                            try:
                                raw = json.loads(msg.data)
                            except json.JSONDecodeError:
                                continue
                            norm = normalize_paseo_event(node["name"], raw)
                            if norm:
                                await self._on_event(norm)
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                logger.debug("Paseo WS [%s] reconnecting in %.0fs: %s", node["name"], backoff, exc)
            if self._running:
                await asyncio.sleep(backoff)
                backoff = min(backoff * 1.5, 60.0)

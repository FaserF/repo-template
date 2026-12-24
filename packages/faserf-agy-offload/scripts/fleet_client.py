"""Zero-dependency Fleet node health and A2A JSON-RPC 2.0 client."""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from typing import Any


def load_nodes() -> list[dict[str, str]]:
    """Read fleet node descriptors from FLEET_NODES_JSON env var."""
    raw = os.environ.get("FLEET_NODES_JSON", "").strip()
    if not raw:
        return []
    parsed = json.loads(raw)
    if not isinstance(parsed, list):
        raise RuntimeError("FLEET_NODES_JSON must be a JSON array of node objects.")
    return [n for n in parsed if isinstance(n, dict) and n.get("url")]


def fleet_status(timeout: int = 5) -> list[dict[str, Any]]:
    """Probe /.well-known/agent.json or /health on each configured fleet node."""
    nodes = load_nodes()
    results: list[dict[str, Any]] = []
    for node in nodes:
        url = str(node["url"]).rstrip("/")
        name = str(node.get("name") or url)
        role = str(node.get("role") or "worker")
        ok = False
        detail = ""
        for probe in ("/.well-known/agent.json", "/health"):
            try:
                req = urllib.request.Request(f"{url}{probe}", method="GET")
                with urllib.request.urlopen(req, timeout=timeout) as resp:
                    if 200 <= resp.status < 300:
                        ok = True
                        detail = f"HTTP {resp.status} ({probe})"
                        break
            except (urllib.error.URLError, OSError) as exc:
                detail = str(exc)[:100]
        results.append({"name": name, "role": role, "online": ok, "detail": detail})
    return results


def a2a_call(
    url: str,
    method: str,
    params: dict[str, Any] | None = None,
    *,
    timeout: int = 20,
) -> Any:
    """Invoke a JSON-RPC 2.0 method on an A2A-compatible endpoint."""
    payload = {"jsonrpc": "2.0", "id": 1, "method": method, "params": params or {}}
    req = urllib.request.Request(
        url.rstrip("/"),
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"A2A HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"A2A unreachable: {exc.reason}") from exc

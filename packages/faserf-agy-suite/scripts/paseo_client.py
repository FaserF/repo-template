"""Zero-dependency HTTP client for Paseo and OpenCode async delegation."""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config


def _resolve_base(base_env: str) -> str:
    base = os.environ.get(base_env, "").strip().rstrip("/")
    if not base:
        services = load_config().get("services", {})
        cfg_key = "opencode_url" if base_env == "OPENCODE_URL" else "paseo_url"
        base = str(services.get(cfg_key) or "").strip().rstrip("/")
    if not base and base_env == "OPENCODE_URL":
        base = os.environ.get("PASEO_URL", "").strip().rstrip("/") or str(
            load_config().get("services", {}).get("paseo_url") or ""
        ).strip().rstrip("/")
    if not base:
        raise RuntimeError(f"{base_env} is not set (configure in Settings UI or env).")
    return base


def _resolve_token(base_env: str) -> str:
    if base_env == "OPENCODE_URL":
        return os.environ.get("PASEO_TOKEN", "").strip() or get_service_token("opencode") or get_service_token("paseo")
    return os.environ.get("PASEO_TOKEN", "").strip() or get_service_token("paseo")


def _request(
    base_env: str,
    path: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    timeout: int = 20,
) -> Any:
    base = _resolve_base(base_env)
    headers = {"Accept": "application/json"}
    token = _resolve_token(base_env)
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(f"{base}{path}", data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8", errors="replace")
            return json.loads(raw) if raw.strip() else {}
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"{base_env} HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"{base_env} unreachable: {exc.reason}") from exc


def paseo_list() -> Any:
    """List active Paseo coding agents."""
    return _request("PASEO_URL", "/api/agents")


def paseo_spawn(repo: str, prompt: str, *, mode: str = "coding") -> Any:
    """Spawn a new Paseo coding agent."""
    payload: dict[str, Any] = {"prompt": prompt, "mode": mode}
    if repo:
        payload["repo"] = repo
    return _request("PASEO_URL", "/api/agents", method="POST", payload=payload)


def paseo_status(agent_id: str) -> Any:
    """Fetch status of a Paseo agent by ID."""
    return _request("PASEO_URL", f"/api/agents/{agent_id}")


def paseo_stop(agent_id: str) -> Any:
    """Stop a running Paseo agent."""
    return _request("PASEO_URL", f"/api/agents/{agent_id}/stop", method="POST", payload={})


def opencode_run(prompt: str, *, directory: str = "") -> Any:
    """Start an OpenCode background session."""
    body: dict[str, Any] = {"prompt": prompt}
    if directory:
        body["directory"] = directory
    return _request("OPENCODE_URL", "/session", method="POST", payload=body)


def opencode_status(session_id: str) -> Any:
    """Fetch status of an OpenCode session."""
    return _request("OPENCODE_URL", f"/session/{session_id}")

"""Zero-dependency HTTP client for Paseo and OpenCode async delegation."""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from typing import Any


def _request(
    base_env: str,
    path: str,
    *,
    method: str = "GET",
    payload: dict[str, Any] | None = None,
    timeout: int = 20,
) -> Any:
    base = os.environ.get(base_env, "").strip().rstrip("/")
    if not base and base_env == "OPENCODE_URL":
        base = os.environ.get("PASEO_URL", "").strip().rstrip("/")
    if not base:
        raise RuntimeError(f"{base_env} is not set.")
    headers = {"Accept": "application/json"}
    token = os.environ.get("PASEO_TOKEN", "").strip()
    if token:
        headers["Authorization"] = f"Bearer {token}"
    data = None
    if payload is not None:
        headers["Content-Type"] = "application/json"
        data = json.dumps(payload).encode("utf-8")
    req = urllib.request.Request(f"{base}{path}", data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            raw = resp.read().decode("utf-8")
            return json.loads(raw) if raw.strip() else {}
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="ignore")[:240]
        raise RuntimeError(f"{base_env} HTTP {exc.code}: {body}") from exc
    except urllib.error.URLError as exc:
        raise RuntimeError(f"{base_env} unreachable: {exc.reason}") from exc


def paseo_list() -> Any:
    return _request("PASEO_URL", "/api/agents")


def paseo_spawn(repo: str, prompt: str, *, mode: str = "coding") -> Any:
    return _request(
        "PASEO_URL",
        "/api/agents",
        method="POST",
        payload={"repo": repo, "prompt": prompt, "mode": mode},
    )


def paseo_status(agent_id: str) -> Any:
    return _request("PASEO_URL", f"/api/agents/{agent_id}")


def paseo_stop(agent_id: str) -> Any:
    return _request("PASEO_URL", f"/api/agents/{agent_id}/stop", method="POST", payload={})


def opencode_run(prompt: str, *, directory: str = "") -> Any:
    body: dict[str, Any] = {"prompt": prompt}
    if directory:
        body["directory"] = directory
    return _request("OPENCODE_URL", "/session", method="POST", payload=body)


def opencode_status(session_id: str) -> Any:
    return _request("OPENCODE_URL", f"/session/{session_id}")

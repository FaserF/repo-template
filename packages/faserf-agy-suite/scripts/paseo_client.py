"""MCPHub-first client for Paseo and OpenCode async delegation with direct REST fallback."""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from typing import Any

from auth_manager import get_service_token
from config_store import load_config
from mcphub_proxy import call_mcphub_tool

DEFAULT_PASEO_PROVIDER = "opencode/auto"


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


def _extract_mcp_payload(res: dict[str, Any]) -> Any:
    """Extract JSON payload from MCPHub tool result (strips text headers like 'agents_count=4')."""
    result = res.get("result")
    if isinstance(result, dict):
        structured = result.get("structuredContent")
        if structured is not None:
            return structured
        content = result.get("content")
        if isinstance(content, list):
            for item in content:
                if not isinstance(item, dict):
                    continue
                text = str(item.get("text") or "").strip()
                if not text:
                    continue
                for marker in ("{", "["):
                    idx = text.find(marker)
                    if idx >= 0:
                        try:
                            return json.loads(text[idx:])
                        except json.JSONDecodeError:
                            continue
                return {"text": text}
    return result if result is not None else {}


def _mcphub_configured() -> bool:
    return bool(str(load_config().get("services", {}).get("mcphub_url") or "").strip())


def paseo_hosts() -> Any:
    """List available Paseo worker hosts via MCPHub."""
    res = call_mcphub_tool("paseo-list_hosts", {}, timeout_s=15)
    if not res.get("ok"):
        raise RuntimeError(str(res.get("error") or "paseo-list_hosts failed"))
    return _extract_mcp_payload(res)


def paseo_list() -> Any:
    """List active Paseo coding agents (MCPHub-first with REST fallback)."""
    if _mcphub_configured():
        res = call_mcphub_tool("paseo-list_agents", {"limit": 20, "includeBackground": True}, timeout_s=15)
        if res.get("ok"):
            return _extract_mcp_payload(res)
    return _request("PASEO_URL", "/api/agents")


def paseo_spawn(
    repo: str,
    prompt: str,
    *,
    mode: str = "coding",
    title: str = "",
    provider: str = "",
) -> Any:
    """Spawn a new Paseo coding agent (MCPHub-first with REST fallback)."""
    resolved_provider = (
        provider.strip()
        or os.environ.get("PASEO_PROVIDER", "").strip()
        or str(load_config().get("modules", {}).get("fswarm", {}).get("paseo_provider") or "").strip()
        or DEFAULT_PASEO_PROVIDER
    )
    first_line = prompt.strip().splitlines()[0] if prompt.strip() else "fswarm coding task"
    clean_title = (title.strip() or first_line)[:60].strip() or "fswarm coding task"
    full_prompt = f"[Repo: {repo}]\n{prompt}" if repo else prompt

    if _mcphub_configured():
        res = call_mcphub_tool(
            "paseo-create_agent",
            {
                "title": clean_title,
                "provider": resolved_provider,
                "initialPrompt": full_prompt,
                "background": True,
            },
            timeout_s=30,
        )
        if res.get("ok"):
            return _extract_mcp_payload(res)
        err = res.get("error")
        if isinstance(err, dict) and err.get("isError"):
            detail = _extract_mcp_payload({"result": err})
            raise RuntimeError(f"Paseo MCPHub error: {json.dumps(detail, ensure_ascii=False)[:240]}")

    payload: dict[str, Any] = {"prompt": prompt, "mode": mode}
    if repo:
        payload["repo"] = repo
    return _request("PASEO_URL", "/api/agents", method="POST", payload=payload)


def paseo_status(agent_id: str) -> Any:
    """Fetch status of a Paseo agent by ID (MCPHub-first with REST fallback)."""
    if _mcphub_configured():
        res = call_mcphub_tool("paseo-get_agent_status", {"agentId": agent_id}, timeout_s=15)
        if res.get("ok"):
            return _extract_mcp_payload(res)
    return _request("PASEO_URL", f"/api/agents/{agent_id}")


def paseo_stop(agent_id: str) -> Any:
    """Stop a running Paseo agent (MCPHub-first with REST fallback)."""
    if _mcphub_configured():
        res = call_mcphub_tool("paseo-cancel_agent", {"agentId": agent_id}, timeout_s=15)
        if res.get("ok"):
            return _extract_mcp_payload(res)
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

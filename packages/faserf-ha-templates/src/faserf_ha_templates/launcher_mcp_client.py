"""Shared zero-dependency Streamable HTTP client for the SmartHome Launcher MCP server.

Supports both direct Home Assistant endpoints (``/api/smarthome_launcher/mcp``, tool names
like ``launcher_adb_command``) and MCPHub ``$smart`` gateways (prefixed tool names like
``smarthome-launcher-launcher_adb_command``). Zero hardcoded hostnames or tokens.
"""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from typing import Any


def parse_mcp_body(raw: str) -> dict[str, Any]:
    """Parse a JSON or SSE-framed MCP Streamable HTTP response body."""
    text = raw.strip()
    if not text:
        return {}
    if text.startswith("{"):
        data = json.loads(text)
        return data if isinstance(data, dict) else {}
    last_obj: dict[str, Any] = {}
    for line in text.splitlines():
        if line.startswith("data:"):
            chunk = line[5:].strip()
            if chunk.startswith("{"):
                data = json.loads(chunk)
                if isinstance(data, dict):
                    last_obj = data
    return last_obj


def extract_tool_payload(result: dict[str, Any]) -> dict[str, Any]:
    """Extract a structured dict from an MCP ``tools/call`` result payload."""
    if not isinstance(result, dict):
        return {"ok": False, "error": "invalid_mcp_result"}
    content = result.get("content")
    if isinstance(content, list):
        for item in content:
            if isinstance(item, dict) and item.get("type") == "text":
                raw_text = str(item.get("text") or "").strip()
                if raw_text.startswith("{"):
                    try:
                        parsed = json.loads(raw_text)
                        if isinstance(parsed, dict):
                            return parsed
                    except ValueError:
                        return {"ok": not bool(result.get("isError")), "text": raw_text}
                return {"ok": not bool(result.get("isError")), "text": raw_text}
    if "ok" in result:
        return result
    return {"ok": not bool(result.get("isError")), "result": result}


def _default_http_json(
    url: str,
    payload: dict[str, Any],
    *,
    headers: dict[str, str] | None = None,
    timeout: int = 120,
) -> tuple[int, str, dict[str, str]]:
    req_headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
    }
    if headers:
        req_headers.update(headers)
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers=req_headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            return resp.status, resp.read().decode("utf-8", errors="replace"), resp_headers
    except urllib.error.HTTPError as exc:
        resp_headers = {k.lower(): v for k, v in exc.headers.items()} if exc.headers else {}
        return exc.code, exc.read().decode("utf-8", errors="replace"), resp_headers
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return 0, f"Network/timeout error: {exc}", {}


class LauncherMcpClient:
    """Synchronous Streamable HTTP client for ``smarthome-launcher`` MCP tools."""

    def __init__(
        self,
        endpoint_url: str,
        *,
        token: str = "",
        tool_prefix: str | None = None,
        timeout: int = 120,
        use_mcphub_wrapper: bool | None = None,
        http_post: Any = None,
    ) -> None:
        self.endpoint_url = endpoint_url.strip()
        self.token = token.strip()
        self.timeout = timeout
        self._http_post = http_post or _default_http_json
        self._session_id = ""
        self._req_id = 0
        is_mcphub = "/mcp/$smart" in self.endpoint_url or "/mcp/" in self.endpoint_url
        self.use_mcphub_wrapper = is_mcphub if use_mcphub_wrapper is None else use_mcphub_wrapper
        if tool_prefix is None:
            self.tool_prefix = "cevlon-" if is_mcphub else ""
        else:
            self.tool_prefix = tool_prefix

    @classmethod
    def from_env(cls) -> LauncherMcpClient:
        """Build a client from standard env vars (direct Cevlon MCP or MCPHub)."""
        url = (
            os.environ.get("CEVLON_MCP_URL", "").strip()
            or os.environ.get("CEVLON_HA_MCP_URL", "").strip()
            or os.environ.get("SMARTHOME_LAUNCHER_MCP_URL", "").strip()
            or os.environ.get("MCPHUB_URL", "").strip()
        )
        token = (
            os.environ.get("CEVLON_MCP_TOKEN", "").strip()
            or os.environ.get("CEVLON_HA_MCP_TOKEN", "").strip()
            or os.environ.get("SMARTHOME_LAUNCHER_MCP_TOKEN", "").strip()
            or os.environ.get("MCPHUB_TOKEN", "").strip()
        )
        if not url:
            ha_url = os.environ.get("HA_URL", "").strip().rstrip("/")
            if ha_url:
                url = f"{ha_url}/api/cevlon/mcp"
        return cls(url, token=token)

    def _headers(self) -> dict[str, str]:
        headers: dict[str, str] = {}
        if self.token:
            headers["Authorization"] = f"Bearer {self.token}"
        if self._session_id:
            headers["mcp-session-id"] = self._session_id
        return headers

    def _next_id(self) -> int:
        self._req_id += 1
        return self._req_id

    def initialize(self) -> str:
        """Perform MCP initialize handshake and cache ``mcp-session-id`` if issued."""
        if not self.endpoint_url:
            return ""
        payload = {
            "jsonrpc": "2.0",
            "id": self._next_id(),
            "method": "initialize",
            "params": {
                "protocolVersion": "2025-03-26",
                "capabilities": {},
                "clientInfo": {"name": "faserf-launcher-mcp-client", "version": "1.0.0"},
            },
        }
        status, _raw, resp_headers = self._http_post(
            self.endpoint_url, payload, headers=self._headers(), timeout=min(self.timeout, 30)
        )
        if 200 <= status < 400:
            self._session_id = resp_headers.get("mcp-session-id", "")
        return self._session_id

    def resolve_tool_name(self, short_name: str) -> str:
        """Apply the configured MCPHub prefix unless already present."""
        if self.tool_prefix and not short_name.startswith(self.tool_prefix):
            return f"{self.tool_prefix}{short_name}"
        return short_name

    def call_tool(self, short_name: str, arguments: dict[str, Any] | None = None) -> dict[str, Any]:
        """Invoke a Launcher MCP tool, automatically unwrapping MCPHub ``$smart`` responses."""
        if not self.endpoint_url:
            return {"ok": False, "error": "missing_endpoint_url"}
        full_name = self.resolve_tool_name(short_name)
        args = dict(arguments or {})
        headers = self._headers()

        def _invoke(rpc_name: str, rpc_args: dict[str, Any]) -> tuple[int, dict[str, Any], str]:
            rpc = {
                "jsonrpc": "2.0",
                "id": self._next_id(),
                "method": "tools/call",
                "params": {"name": rpc_name, "arguments": rpc_args},
            }
            status, raw, _hdrs = self._http_post(
                self.endpoint_url, rpc, headers=headers, timeout=self.timeout
            )
            return status, parse_mcp_body(raw), raw

        if self.use_mcphub_wrapper:
            status, parsed, raw = _invoke(
                "mcphub_call_tool", {"tool_name": full_name, "arguments": args}
            )
            result = parsed.get("result") or {}
            needs_direct = (
                status == 0
                or status >= 400
                or "error" in parsed
                or (
                    bool(result.get("isError"))
                    and "not available" in str(result.get("content") or "").lower()
                )
            )
            if not needs_direct:
                return extract_tool_payload(result)

        status, parsed, raw = _invoke(full_name, args)
        if status >= 400 or status == 0:
            return {"ok": False, "error": f"HTTP {status}: {raw[:200]}"}
        if "error" in parsed:
            return {"ok": False, "error": str(parsed["error"])[:240]}
        return extract_tool_payload(parsed.get("result") or {})

    # --- Typed convenience helpers ---

    def list_devices(self) -> dict[str, Any]:
        return self.call_tool("cevlon_list_devices", {})

    def adb_command(
        self, device: str, command: str, *, telegram_approved: bool = False
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device, "command": command}
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_adb_command", args)

    def screenshot(self, device: str, *, telegram_approved: bool = False) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device}
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_screenshot", args)

    def ui_tree(self, device: str, *, max_nodes: int = 80) -> dict[str, Any]:
        return self.call_tool("cevlon_ui_tree", {"device": device, "max_nodes": max_nodes})

    def ui_action(
        self,
        device: str,
        action: str,
        params: dict[str, Any] | None = None,
        *,
        telegram_approved: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device, "action": action, "params": params or {}}
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_ui_action", args)

    def logcat(
        self,
        device: str,
        *,
        lines: int = 120,
        filter_spec: str = "",
        tag: str = "",
        telegram_approved: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device, "lines": lines}
        if filter_spec:
            args["filter"] = filter_spec
        if tag:
            args["tag"] = tag
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_logcat", args)

    def install_apk(
        self, device: str, url: str, *, telegram_approved: bool = False
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device, "url": url}
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_install_apk", args)

    def launch_app(self, device: str, package: str) -> dict[str, Any]:
        return self.call_tool("cevlon_launch_app", {"device": device, "package": package})

    def stop_app(self, device: str, package: str) -> dict[str, Any]:
        return self.call_tool("cevlon_stop_app", {"device": device, "package": package})

    def list_apps(self, device: str) -> dict[str, Any]:
        return self.call_tool("cevlon_list_apps", {"device": device})

    def set_tweak(
        self, device: str, key: str, value: Any, *, telegram_approved: bool = False
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device, "key": key, "value": value}
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_set_tweak", args)

    def debloat(
        self,
        device: str,
        action: str = "list",
        packages: list[str] | None = None,
        *,
        telegram_approved: bool = False,
    ) -> dict[str, Any]:
        args: dict[str, Any] = {"device": device, "action": action}
        if packages is not None:
            args["packages"] = packages
        if telegram_approved:
            args["telegram_approved"] = True
        return self.call_tool("cevlon_debloat", args)

    def phone_rpc(
        self,
        device: str,
        tool: str,
        arguments: dict[str, Any] | None = None,
    ) -> dict[str, Any]:
        """Dispatch a migrated phone tool (vitals, notifications, sms, calls, control)."""
        args = dict(arguments or {})
        args["device"] = device
        return self.call_tool(tool, args)

#!/usr/bin/env python3
"""MCPHub-first remote command runner with smart compaction and native SSH fallback.

Zero external dependencies (Python 3.14+ stdlib only). No hardcoded hosts, domains, or tokens.

Environment variables:
- MCPHUB_URL: Streamable HTTP endpoint (e.g. https://<gateway>/mcp/$smart)
- MCPHUB_TOKEN: Bearer token for MCPHub (or fetched via Infisical when enabled)
- MCPHUB_USE_INFISICAL: "true"/"1" to fetch MCPHUB_URL/MCPHUB_TOKEN via `infisical secrets get`
- MCPHUB_REMOTE_HOST_MAP_JSON: Optional JSON mapping alias -> {"tool": "...", "fallback_tool": "...", "ssh_host": "..."}
- MCPHUB_COMPACT_MAX_LINES: Default max lines before compaction (default: 60)
- MCPHUB_COMPACT_MAX_CHARS: Default max chars before compaction (default: 4000)
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Any

try:
    from scripts.mcphub_compact import (
        DEFAULT_MAX_CHARS,
        DEFAULT_MAX_LINES,
        compact_output,
    )
except ImportError:
    from mcphub_compact import (  # type: ignore[import-not-found,no-redef]
        DEFAULT_MAX_CHARS,
        DEFAULT_MAX_LINES,
        compact_output,
    )

__version__ = "12.6.10"

DEFAULT_TIMEOUT_SECONDS = 60

DEFAULT_HOST_ROUTES: dict[str, dict[str, str]] = {
    "dell": {
        "tool": "compute-workers-dell_host_exec",
        "ssh_host": "dell-worker",
        "cmd_arg": "command",
    },
    "dell-worker": {
        "tool": "compute-workers-dell_host_exec",
        "ssh_host": "dell-worker",
        "cmd_arg": "command",
    },
    "notebook": {
        "tool": "notebook-worker-notebook_host_exec",
        "ssh_host": "latitude-worker",
        "cmd_arg": "command",
    },
    "latitude": {
        "tool": "notebook-worker-notebook_host_exec",
        "ssh_host": "latitude-worker",
        "cmd_arg": "command",
    },
    "latitude-worker": {
        "tool": "notebook-worker-notebook_host_exec",
        "ssh_host": "latitude-worker",
        "cmd_arg": "command",
    },
    "oracle": {"tool": "", "ssh_host": "oracle-vm", "cmd_arg": "command"},
    "oracle-vm": {"tool": "", "ssh_host": "oracle-vm", "cmd_arg": "command"},
    "ha": {"tool": "", "ssh_host": "ha", "cmd_arg": "command"},
    "home-assistant": {"tool": "", "ssh_host": "ha", "cmd_arg": "command"},
}


@dataclass(slots=True)
class RemoteResult:
    """Result from a remote command executed via MCPHub or native SSH fallback."""

    host: str
    transport: str
    exit_code: int
    output: str
    raw_path: str | None = None
    compacted: bool = False
    saved_pct: int = 0
    fallback_reason: str | None = None


def _is_truthy(value: str | None) -> bool:
    return bool(value and value.strip().lower() in ("1", "true", "yes", "on"))


def _safe_int_env(name: str, default: int) -> int:
    raw = os.environ.get(name, "").strip()
    if not raw:
        return default
    try:
        parsed = int(raw)
    except ValueError:
        return default
    return parsed if parsed > 0 else default


def resolve_host_route(host: str) -> dict[str, str]:
    """Resolve MCPHub tool route and SSH fallback alias for a logical host name."""
    key = host.strip().lower()
    routes = dict(DEFAULT_HOST_ROUTES)
    custom_raw = os.environ.get("MCPHUB_REMOTE_HOST_MAP_JSON", "").strip()
    if custom_raw:
        try:
            custom_map = json.loads(custom_raw)
        except json.JSONDecodeError:
            custom_map = {}
        if isinstance(custom_map, dict):
            for name, cfg in custom_map.items():
                if isinstance(cfg, dict):
                    routes[str(name).strip().lower()] = {
                        str(k): str(v) for k, v in cfg.items() if v is not None
                    }
    if key in routes:
        return routes[key]
    return {"tool": "", "ssh_host": host.strip(), "cmd_arg": "command"}


def _infisical_get(secret_name: str) -> str:
    """Read a single secret value via the local Infisical CLI without logging it."""
    if not secret_name:
        return ""
    try:
        proc = subprocess.run(
            ["infisical", "secrets", "get", secret_name, "--plain", "--silent"],
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=15,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired):
        return ""
    if proc.returncode != 0:
        return ""
    return proc.stdout.strip()


def resolve_mcphub_credentials() -> tuple[str, str]:
    """Return ``(url, token)`` from env, optionally falling back to Infisical CLI."""
    url = os.environ.get("MCPHUB_URL", "").strip()
    token = os.environ.get("MCPHUB_TOKEN", "").strip()
    use_infisical = _is_truthy(os.environ.get("MCPHUB_USE_INFISICAL"))
    if use_infisical:
        if not url:
            url = _infisical_get("MCPHUB_URL")
        if not token:
            token = _infisical_get("MCPHUB_TOKEN")
    return url, token


def parse_mcp_body(raw: str) -> dict[str, Any]:
    """Parse either a plain JSON object or an SSE ``data:`` payload from MCPHub."""
    stripped = raw.strip()
    if not stripped:
        return {}
    if stripped.startswith("{"):
        data = json.loads(stripped)
        return data if isinstance(data, dict) else {}
    last_obj: dict[str, Any] = {}
    for line in stripped.splitlines():
        if line.startswith("data:"):
            chunk = line[5:].strip()
            if chunk.startswith("{"):
                parsed = json.loads(chunk)
                if isinstance(parsed, dict):
                    last_obj = parsed
    return last_obj


def _http_post_json(
    url: str,
    payload: dict[str, Any],
    headers: dict[str, str],
    timeout: int,
) -> tuple[int, str, dict[str, str]]:
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers=headers,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            return (
                resp.status,
                resp.read().decode("utf-8", errors="replace"),
                resp_headers,
            )
    except urllib.error.HTTPError as exc:
        resp_headers = (
            {k.lower(): v for k, v in exc.headers.items()} if exc.headers else {}
        )
        return exc.code, exc.read().decode("utf-8", errors="replace"), resp_headers
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return 0, f"Network/timeout error: {exc}", {}


def _extract_tool_text(response_obj: dict[str, Any]) -> tuple[str, bool]:
    """Extract concatenated text and ``isError`` flag from an MCP JSON-RPC response."""
    if "error" in response_obj and response_obj["error"]:
        return json.dumps(response_obj["error"], ensure_ascii=False), True
    result = response_obj.get("result")
    if not isinstance(result, dict):
        return json.dumps(response_obj, ensure_ascii=False), False
    is_error = bool(result.get("isError"))
    content = result.get("content")
    if isinstance(content, list):
        parts: list[str] = []
        for item in content:
            if isinstance(item, dict) and item.get("type") == "text":
                parts.append(str(item.get("text", "")))
        if parts:
            return "\n".join(parts), is_error
    return json.dumps(result, ensure_ascii=False), is_error


def call_mcphub_tool(
    url: str,
    token: str,
    tool_name: str,
    arguments: dict[str, Any],
    *,
    timeout: int = DEFAULT_TIMEOUT_SECONDS,
) -> tuple[bool, int, str]:
    """Call an MCPHub tool via ``$smart`` ``call_tool`` (or direct MCP tool call).

    Returns ``(transport_ok, exit_code, text_output)``.
    """
    headers = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
        "Authorization": f"Bearer {token}",
    }
    init_payload = {
        "jsonrpc": "2.0",
        "id": 1,
        "method": "initialize",
        "params": {
            "protocolVersion": "2025-03-26",
            "capabilities": {},
            "clientInfo": {
                "name": "repo-template-mcphub-remote",
                "version": __version__,
            },
        },
    }
    status, _raw, resp_headers = _http_post_json(
        url, init_payload, headers, timeout=min(20, max(5, timeout))
    )
    if status < 200 or status >= 300:
        return False, 1, f"MCPHub initialize failed (HTTP {status})"
    session_id = resp_headers.get("mcp-session-id", "")
    if session_id:
        headers["mcp-session-id"] = session_id

    use_smart = "$smart" in url
    rpc_name = "call_tool" if use_smart else tool_name
    rpc_args = (
        {"toolName": tool_name, "arguments": arguments} if use_smart else arguments
    )
    call_payload = {
        "jsonrpc": "2.0",
        "id": 2,
        "method": "tools/call",
        "params": {"name": rpc_name, "arguments": rpc_args},
    }
    status, raw, _ = _http_post_json(url, call_payload, headers, timeout=timeout + 15)
    if status < 200 or status >= 300:
        return False, 1, f"MCPHub tools/call failed (HTTP {status})"
    try:
        parsed = parse_mcp_body(raw)
    except json.JSONDecodeError as exc:
        return False, 1, f"MCPHub returned invalid JSON: {exc}"
    text, is_error = _extract_tool_text(parsed)
    return True, (1 if is_error else 0), text


def run_ssh_fallback(
    ssh_host: str,
    command: str,
    *,
    cwd: str | None = None,
    timeout: int = DEFAULT_TIMEOUT_SECONDS,
) -> tuple[int, str]:
    """Execute a command using native ``ssh`` in non-interactive batch mode."""
    remote_cmd = f"cd {cwd} && {command}" if cwd else command
    cmd = [
        "ssh",
        "-o",
        "BatchMode=yes",
        "-o",
        "ConnectTimeout=10",
        ssh_host,
        remote_cmd,
    ]
    try:
        proc = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            encoding="utf-8",
            errors="replace",
            timeout=timeout,
            check=False,
        )
    except (OSError, subprocess.TimeoutExpired) as exc:
        return 1, f"Native SSH fallback failed: {exc}"
    combined = proc.stdout
    if proc.stderr:
        combined = f"{combined}\n{proc.stderr}" if combined else proc.stderr
    return proc.returncode, combined


def execute_remote(
    host: str,
    command: str,
    *,
    cwd: str | None = None,
    timeout: int = DEFAULT_TIMEOUT_SECONDS,
    allow_fallback: bool = True,
    compact: bool = True,
    max_lines: int = DEFAULT_MAX_LINES,
    max_chars: int = DEFAULT_MAX_CHARS,
) -> RemoteResult:
    """Execute ``command`` on ``host`` via MCPHub first, falling back to native SSH."""
    route = resolve_host_route(host)
    url, token = resolve_mcphub_credentials()
    fallback_reason = ""
    candidates = [
        t for t in (route.get("tool", ""), route.get("fallback_tool", "")) if t
    ]

    if url and token and candidates:
        args: dict[str, Any] = {
            route.get("cmd_arg", "command"): command,
            "timeout_seconds": timeout,
        }
        if cwd:
            args["cwd"] = cwd
        for tool_name in candidates:
            ok, exit_code, raw_out = call_mcphub_tool(
                url, token, tool_name, args, timeout=timeout
            )
            if ok:
                if compact:
                    text, raw_path, was_compacted, saved = compact_output(
                        raw_out,
                        exit_code=exit_code,
                        max_lines=max_lines,
                        max_chars=max_chars,
                    )
                    return RemoteResult(
                        host,
                        f"mcphub:{tool_name}",
                        exit_code,
                        text,
                        raw_path,
                        was_compacted,
                        saved,
                    )
                return RemoteResult(host, f"mcphub:{tool_name}", exit_code, raw_out)
            fallback_reason = raw_out
    elif not candidates:
        fallback_reason = f"no MCPHub exec tool mapped for host '{host}'"
    else:
        fallback_reason = "MCPHUB_URL or MCPHUB_TOKEN unavailable"

    if not allow_fallback:
        return RemoteResult(
            host=host,
            transport="none",
            exit_code=1,
            output=f"MCPHub execution failed and fallback disabled: {fallback_reason}",
            fallback_reason=fallback_reason,
        )

    exit_code, raw_out = run_ssh_fallback(
        route.get("ssh_host", host), command, cwd=cwd, timeout=timeout
    )
    if compact:
        text, raw_path, was_compacted, saved = compact_output(
            raw_out, exit_code=exit_code, max_lines=max_lines, max_chars=max_chars
        )
        return RemoteResult(
            host,
            "ssh-fallback",
            exit_code,
            text,
            raw_path,
            was_compacted,
            saved,
            fallback_reason,
        )
    return RemoteResult(
        host, "ssh-fallback", exit_code, raw_out, fallback_reason=fallback_reason
    )


def _build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="MCPHub-first remote runner with SSH fallback"
    )
    sub = parser.add_subparsers(dest="subcommand", required=True)

    p_exec = sub.add_parser("exec", help="Execute a command on a logical host")
    p_exec.add_argument(
        "host", help="Logical host alias (dell, notebook, oracle, ha, ...)"
    )
    p_exec.add_argument("command", help="Shell/PowerShell command to execute")
    p_exec.add_argument("--cwd", default=None, help="Working directory on target host")
    p_exec.add_argument("--timeout", type=int, default=DEFAULT_TIMEOUT_SECONDS)
    p_exec.add_argument(
        "--no-fallback", action="store_true", help="Disable native SSH fallback"
    )
    p_exec.add_argument("--raw", action="store_true", help="Skip output compaction")
    p_exec.add_argument("--json", action="store_true", help="Emit JSON result metadata")

    p_compact = sub.add_parser(
        "compact", help="Compact verbose text from file or stdin"
    )
    p_compact.add_argument(
        "path", nargs="?", default="-", help="Input file path or '-' for stdin"
    )
    p_compact.add_argument(
        "--max-lines",
        type=int,
        default=_safe_int_env("MCPHUB_COMPACT_MAX_LINES", DEFAULT_MAX_LINES),
    )
    p_compact.add_argument(
        "--max-chars",
        type=int,
        default=_safe_int_env("MCPHUB_COMPACT_MAX_CHARS", DEFAULT_MAX_CHARS),
    )
    return parser


def main(argv: list[str] | None = None) -> int:
    args = _build_parser().parse_args(argv)
    if args.subcommand == "compact":
        raw = (
            sys.stdin.read()
            if args.path == "-"
            else Path(args.path).read_text(encoding="utf-8", errors="replace")
        )
        compacted, _raw_path, _flag, _saved = compact_output(
            raw, max_lines=args.max_lines, max_chars=args.max_chars
        )
        print(compacted)
        return 0

    result = execute_remote(
        args.host,
        args.command,
        cwd=args.cwd,
        timeout=args.timeout,
        allow_fallback=not args.no_fallback,
        compact=not args.raw,
        max_lines=_safe_int_env("MCPHUB_COMPACT_MAX_LINES", DEFAULT_MAX_LINES),
        max_chars=_safe_int_env("MCPHUB_COMPACT_MAX_CHARS", DEFAULT_MAX_CHARS),
    )
    if args.json:
        print(json.dumps(asdict(result), ensure_ascii=False))
    else:
        print(result.output)
    return result.exit_code


if __name__ == "__main__":
    raise SystemExit(main())

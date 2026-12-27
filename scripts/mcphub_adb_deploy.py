#!/usr/bin/env python3
"""Universal MCPHub ADB APK deployer & Home Assistant Telegram webhook notifier.

Zero hardcoded URLs, tokens, or personal domains. Configure strictly via env vars:
- MCPHUB_URL: MCPHub Streamable HTTP endpoint (e.g. .../mcp/$smart)
- MCPHUB_TOKEN: Bearer token for MCPHub
- ADB_DEVICE: Target device selector for smarthome-launcher MCP (default: "pixel")
- ADB_DEPLOY_ENABLED: "true"/"false" toggle (default: "true")
- HA_WEBHOOK_URL: Optional Home Assistant webhook URL for Telegram notifications
- TELEGRAM_NOTIFY_ENABLED: "true"/"false" toggle (default: "true")
- APK_PACKAGE_MAP_JSON: Optional JSON object mapping apk prefix -> Android package name
- GITHUB_TOKEN / GITHUB_REPOSITORY / RELEASE_TAG / APKS_DIR: Release asset resolution
"""

from __future__ import annotations

import json
import os
import urllib.error
import urllib.request
from pathlib import Path
from typing import Any

__version__ = "12.3.0"

DEFAULT_PACKAGE_MAP: dict[str, str] = {
    "youtube": "app.morphe.android.youtube",
    "youtube-music": "app.morphe.android.apps.youtube.music",
    "reddit": "com.reddit.frontpage",
    "soundcloud": "com.soundcloud.android",
    "google-photos": "app.morphe.android.apps.photos",
}


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(
        self,
        req: urllib.request.Request,
        fp: Any,
        code: int,
        msg: str,
        headers: Any,
        newurl: str,
    ) -> None:
        return None


def _is_enabled(name: str, default: bool = True) -> bool:
    raw = os.environ.get(name)
    if raw is None or raw.strip() == "":
        return default
    return raw.strip().lower() in ("1", "true", "yes", "on")


def _http_json(
    url: str,
    payload: dict[str, Any],
    *,
    headers: dict[str, str] | None = None,
    timeout: int = 120,
) -> tuple[int, str, dict[str, str]]:
    hdrs = {
        "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream",
    }
    if headers:
        hdrs.update(headers)
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers=hdrs,
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=timeout) as resp:
            resp_headers = {k.lower(): v for k, v in resp.headers.items()}
            return (
                resp.status,
                resp.read().decode("utf-8", errors="ignore"),
                resp_headers,
            )
    except urllib.error.HTTPError as exc:
        resp_headers = (
            {k.lower(): v for k, v in exc.headers.items()} if exc.headers else {}
        )
        return exc.code, exc.read().decode("utf-8", errors="ignore"), resp_headers
    except (urllib.error.URLError, TimeoutError, OSError) as exc:
        return 0, f"Network/timeout error: {exc}", {}


def _parse_mcp_body(raw: str) -> dict[str, Any]:
    raw = raw.strip()
    if not raw:
        return {}
    if raw.startswith("{"):
        return json.loads(raw)
    last_obj: dict[str, Any] = {}
    for line in raw.splitlines():
        if line.startswith("data:"):
            chunk = line[5:].strip()
            if chunk.startswith("{"):
                last_obj = json.loads(chunk)
    return last_obj


def _init_mcphub_session(mcphub_url: str, headers: dict[str, str]) -> str:
    """Perform MCP Streamable HTTP initialize handshake and return mcp-session-id if issued."""
    init_payload = {
        "jsonrpc": "2.0",
        "id": 0,
        "method": "initialize",
        "params": {
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": {"name": "repo-template-adb-deployer", "version": "1.0.0"},
        },
    }
    status, _raw, resp_headers = _http_json(
        mcphub_url, init_payload, headers=headers, timeout=30
    )
    if status >= 400:
        return ""
    return resp_headers.get("mcp-session-id", "")


def _mcphub_call(
    mcphub_url: str,
    mcphub_token: str,
    tool_name: str,
    arguments: dict[str, Any],
    *,
    session_id: str = "",
    req_id: int = 1,
) -> tuple[bool, str]:
    headers: dict[str, str] = {}
    if mcphub_token:
        headers["Authorization"] = f"Bearer {mcphub_token}"
    if session_id:
        headers["mcp-session-id"] = session_id

    rpc = {
        "jsonrpc": "2.0",
        "id": req_id,
        "method": "tools/call",
        "params": {
            "name": "mcphub_call_tool",
            "arguments": {"tool_name": tool_name, "arguments": arguments},
        },
    }
    status, raw, _hdrs = _http_json(mcphub_url, rpc, headers=headers, timeout=180)
    if status >= 400:
        return False, f"HTTP {status}: {raw[:200]}"
    parsed = _parse_mcp_body(raw)
    result = parsed.get("result") or {}
    needs_direct = "error" in parsed or (
        bool(result.get("isError"))
        and "not available" in str(result.get("content") or "").lower()
    )
    if needs_direct:
        direct_rpc = {
            "jsonrpc": "2.0",
            "id": req_id + 100,
            "method": "tools/call",
            "params": {"name": tool_name, "arguments": arguments},
        }
        status2, raw2, _hdrs2 = _http_json(
            mcphub_url, direct_rpc, headers=headers, timeout=180
        )
        if status2 >= 400:
            return False, f"HTTP {status2}: {raw2[:200]}"
        parsed = _parse_mcp_body(raw2)
        if "error" in parsed:
            return False, str(parsed["error"])[:200]
        result = parsed.get("result") or {}
    if result.get("isError"):
        return False, str(result.get("content") or result)[:200]
    return True, str(result.get("content") or "ok")[:200]


def _resolve_signed_asset_url(api_asset_url: str, token: str) -> str:
    """Resolve a private GitHub Release asset API URL to an unsigned short-lived redirect URL."""
    if not api_asset_url or not token:
        return api_asset_url
    opener = urllib.request.build_opener(_NoRedirectHandler)
    req = urllib.request.Request(
        api_asset_url,
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/octet-stream",
            "User-Agent": "repo-template-adb-deployer",
        },
    )
    try:
        opener.open(req, timeout=30)
        return api_asset_url
    except urllib.error.HTTPError as exc:
        if exc.code in (301, 302, 303, 307, 308):
            loc = exc.headers.get("Location")
            if loc:
                return str(loc)
        print(f"Asset redirect resolve HTTP {exc.code}: {api_asset_url}")
        return api_asset_url


def _get_release_assets(repo: str, tag: str, token: str) -> dict[str, str]:
    if not repo or not token:
        return {}
    url = f"https://api.github.com/repos/{repo}/releases/tags/{tag}"
    req = urllib.request.Request(
        url,
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "User-Agent": "repo-template-adb-deployer",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            data = json.loads(resp.read().decode("utf-8"))
    except (urllib.error.URLError, ValueError) as exc:
        print(f"Failed to query GitHub release assets: {exc}")
        return {}
    assets: dict[str, str] = {}
    for asset in data.get("assets") or []:
        name = str(asset.get("name") or "")
        if name.endswith(".apk"):
            raw_url = str(asset.get("url") or asset.get("browser_download_url") or "")
            assets[name] = _resolve_signed_asset_url(raw_url, token)
    return assets


def _notify_ha(webhook_url: str, message: str, *, enabled: bool = True) -> None:
    if not enabled or not webhook_url:
        return
    st, body, _hdrs = _http_json(webhook_url, {"message": message}, timeout=20)
    print(f"HA webhook notify: HTTP {st} {body[:120]}")


def _load_package_map() -> dict[str, str]:
    raw = os.environ.get("APK_PACKAGE_MAP_JSON", "").strip()
    if raw:
        try:
            loaded = json.loads(raw)
            if isinstance(loaded, dict):
                return {str(k): str(v) for k, v in loaded.items()}
        except ValueError:
            print("Invalid APK_PACKAGE_MAP_JSON; using default mapping.")
    return dict(DEFAULT_PACKAGE_MAP)


def _guess_package(apk_name: str, pkg_map: dict[str, str] | None = None) -> str:
    mapping = pkg_map if pkg_map is not None else DEFAULT_PACKAGE_MAP
    lower = apk_name.lower()
    for prefix, pkg in sorted(mapping.items(), key=lambda x: -len(x[0])):
        if lower.startswith((prefix + "-", prefix + "_")):
            return pkg
    return ""


def main() -> int:
    mcphub_url = os.environ.get("MCPHUB_URL", "").strip()
    mcphub_token = os.environ.get("MCPHUB_TOKEN", "").strip()
    adb_device = os.environ.get("ADB_DEVICE", "pixel").strip() or "pixel"
    adb_enabled = _is_enabled("ADB_DEPLOY_ENABLED", default=True)
    ha_webhook_url = os.environ.get("HA_WEBHOOK_URL", "").strip()
    notify_enabled = _is_enabled("TELEGRAM_NOTIFY_ENABLED", default=True)
    apks_dir = Path(os.environ.get("APKS_DIR", "./release-apks"))
    repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
    gh_token = os.environ.get("GITHUB_TOKEN", "").strip()
    tag = os.environ.get("RELEASE_TAG", "latest").strip() or "latest"
    pkg_map = _load_package_map()

    apk_files = (
        sorted(p.name for p in apks_dir.glob("*.apk")) if apks_dir.is_dir() else []
    )
    if not apk_files:
        print("No APKs found to deploy.")
        return 0

    lines = [f"*Morphe AutoBuilds: {len(apk_files)} APK(s) released*"]
    if not adb_enabled or not mcphub_url:
        reason = "ADB_DEPLOY_ENABLED=false" if not adb_enabled else "MCPHUB_URL not set"
        lines.append(f"Skipping automatic ADB deploy ({reason}).")
        _notify_ha(ha_webhook_url, "\n".join(lines), enabled=notify_enabled)
        return 0

    auth_headers = {"Authorization": f"Bearer {mcphub_token}"} if mcphub_token else {}
    session_id = _init_mcphub_session(mcphub_url, auth_headers)
    ok_dev, dev_msg = _mcphub_call(
        mcphub_url,
        mcphub_token,
        "smarthome-launcher-launcher_list_devices",
        {},
        session_id=session_id,
        req_id=1,
    )
    if not ok_dev:
        lines.append(f"Launcher device check failed: `{dev_msg}`")
        _notify_ha(ha_webhook_url, "\n".join(lines), enabled=notify_enabled)
        print(f"Launcher device check failed: {dev_msg}")
        return 0

    telegram_approved = _is_enabled("ADB_TELEGRAM_APPROVED", default=False)
    assets = _get_release_assets(repo, tag, gh_token)
    for idx, apk_name in enumerate(apk_files, start=2):
        asset_url = assets.get(apk_name) or ""
        if not asset_url:
            lines.append(f"- `{apk_name}`: missing release asset URL")
            continue
        install_args: dict[str, Any] = {
            "device": adb_device,
            "url": asset_url,
        }
        if telegram_approved:
            install_args["telegram_approved"] = True
        ok, msg = _mcphub_call(
            mcphub_url,
            mcphub_token,
            "smarthome-launcher-launcher_install_apk",
            install_args,
            session_id=session_id,
            req_id=idx,
        )
        ver_note = ""
        pkg = _guess_package(apk_name, pkg_map)
        if ok and pkg:
            shell_args: dict[str, Any] = {
                "device": adb_device,
                "command": f"dumpsys package {pkg} | grep versionName | head -n 1",
            }
            if telegram_approved:
                shell_args["telegram_approved"] = True
            ok_v, ver_msg = _mcphub_call(
                mcphub_url,
                mcphub_token,
                "smarthome-launcher-launcher_adb_command",
                shell_args,
                session_id=session_id,
                req_id=idx + 50,
            )
            if ok_v and "versionName=" in ver_msg:
                ver_note = (
                    f" ({ver_msg.split('versionName=', 1)[1].split()[0].strip('"\'')})"
                )
        status_label = f"installed{ver_note}" if ok else f"failed (`{msg}`)"
        lines.append(f"- `{apk_name}`: {status_label}")
        print(f"Deploy {apk_name}: {status_label}")

    _notify_ha(ha_webhook_url, "\n".join(lines), enabled=notify_enabled)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

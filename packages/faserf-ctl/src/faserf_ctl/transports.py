"""Desktop HTTP and Android ADB transports for faserf-ctl."""

from __future__ import annotations

import asyncio
import base64
import json
import logging
import os
import re
from pathlib import Path
from typing import Any

import aiohttp

from faserf_ctl.protocol import ControlError, ControlRequest, ControlResponse

LOGGER = logging.getLogger(__name__)

_BROADCAST_DATA_RE = re.compile(r'data="(.*)"\s*$', re.DOTALL)


def default_control_file() -> Path:
    """Return the default Desktop control.json path for the current OS."""
    local_app_data = os.environ.get("LOCALAPPDATA")
    if local_app_data:
        return Path(local_app_data) / "SmartHomeLauncher" / "control.json"
    xdg_config = os.environ.get("XDG_CONFIG_HOME")
    if xdg_config:
        return Path(xdg_config) / "SmartHomeLauncher" / "control.json"
    return Path.home() / ".config" / "SmartHomeLauncher" / "control.json"


class DesktopTransport:
    """Loopback HTTP transport (127.0.0.1) with Bearer token authentication."""

    def __init__(
        self,
        *,
        url: str | None = None,
        token: str | None = None,
        control_file: Path | None = None,
        timeout: float = 15.0,
    ) -> None:
        self._explicit_url = url
        self._explicit_token = token
        self._control_file = control_file
        self._timeout = timeout

    def _resolve_endpoint(self) -> tuple[str, str]:
        url = self._explicit_url or os.environ.get("FASERF_CONTROL_URL")
        token = self._explicit_token or os.environ.get("FASERF_CONTROL_TOKEN")

        if not url or not token:
            cfg_path = self._control_file or default_control_file()
            if cfg_path.is_file():
                try:
                    raw = json.loads(cfg_path.read_text(encoding="utf-8"))
                except (OSError, json.JSONDecodeError) as exc:
                    LOGGER.warning("Failed to read control file %s: %s", cfg_path, exc)
                    raw = {}
                if isinstance(raw, dict):
                    if not url:
                        if raw.get("url"):
                            url = str(raw["url"])
                        elif raw.get("port"):
                            url = f"http://127.0.0.1:{raw['port']}/control"
                    if not token and raw.get("token"):
                        token = str(raw["token"])

        if not url:
            raise ValueError(
                "Desktop control URL not configured; pass --url or ensure control.json exists"
            )
        return url, token or ""

    async def send(self, request: ControlRequest) -> ControlResponse:
        url, token = self._resolve_endpoint()
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"

        timeout = aiohttp.ClientTimeout(total=self._timeout)
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.post(url, json=request.to_dict(), headers=headers) as resp,
        ):
            text = await resp.text(encoding="utf-8")
            try:
                payload = json.loads(text)
            except json.JSONDecodeError as exc:
                return ControlResponse(
                    id=request.id,
                    ok=False,
                    error=ControlError(
                        code="INVALID_RESPONSE",
                        message=f"HTTP {resp.status}: non-JSON body ({exc})",
                    ),
                )
            if not isinstance(payload, dict):
                return ControlResponse(
                    id=request.id,
                    ok=False,
                    error=ControlError(
                        code="INVALID_RESPONSE",
                        message=f"HTTP {resp.status}: expected JSON object",
                    ),
                )
            return ControlResponse.from_dict(payload)

    async def pull_file(self, remote_path: str, local_path: str) -> str | None:
        src = Path(remote_path)
        if not src.is_file():
            return None
        dst = Path(local_path)
        dst.parent.mkdir(parents=True, exist_ok=True)
        if src.resolve() != dst.resolve():
            dst.write_bytes(src.read_bytes())
        return str(dst)


def parse_broadcast_data(stdout: str) -> str | None:
    """Extract the `data="..."` payload from `adb shell am broadcast` stdout."""
    match = _BROADCAST_DATA_RE.search(stdout.strip())
    if not match:
        return None
    raw = match.group(1).strip()
    return raw if raw else None


class AdbTransport:
    """Android ADB broadcast transport targeting FaserfConfigReceiver."""

    def __init__(
        self,
        *,
        serial: str | None = None,
        package: str = "app.flick.tv",
        receiver: str = "app.flick.tv.FaserfConfigReceiver",
        adb_bin: str = "adb",
        timeout: float = 30.0,
    ) -> None:
        self._serial = serial or os.environ.get("FASERF_ANDROID_SERIAL")
        self._package = package
        self._receiver = receiver
        self._adb_bin = adb_bin
        self._timeout = timeout

    def _base_cmd(self) -> list[str]:
        cmd = [self._adb_bin]
        if self._serial:
            cmd.extend(["-s", self._serial])
        return cmd

    def build_broadcast_argv(self, request: ControlRequest) -> list[str]:
        payload_bytes = json.dumps(request.to_dict(), separators=(",", ":")).encode(
            "utf-8"
        )
        encoded = base64.b64encode(payload_bytes).decode("ascii")
        return [
            *self._base_cmd(),
            "shell",
            "am",
            "broadcast",
            "-a",
            f"{self._package}.CONFIG_CMD",
            "-n",
            f"{self._package}/{self._receiver}",
            "--es",
            "cmd",
            "control",
            "--es",
            "json",
            encoded,
        ]

    async def _run_adb(self, argv: list[str]) -> tuple[int, str, str]:
        proc = await asyncio.create_subprocess_exec(
            *argv,
            stdout=asyncio.subprocess.PIPE,
            stderr=asyncio.subprocess.PIPE,
        )
        try:
            stdout_b, stderr_b = await asyncio.wait_for(
                proc.communicate(), timeout=self._timeout
            )
        except TimeoutError as exc:
            proc.kill()
            await proc.communicate()
            raise TimeoutError(f"ADB command timed out after {self._timeout}s") from exc
        return (
            proc.returncode or 0,
            stdout_b.decode("utf-8", errors="replace"),
            stderr_b.decode("utf-8", errors="replace"),
        )

    async def send(self, request: ControlRequest) -> ControlResponse:
        argv = self.build_broadcast_argv(request)
        rc, stdout, stderr = await self._run_adb(argv)
        if rc != 0:
            return ControlResponse(
                id=request.id,
                ok=False,
                error=ControlError(
                    code="ADB_ERROR",
                    message=(stderr.strip() or stdout.strip() or f"adb exited {rc}"),
                ),
            )
        data_str = parse_broadcast_data(stdout)
        if not data_str:
            return ControlResponse(
                id=request.id,
                ok=False,
                error=ControlError(
                    code="EMPTY_BROADCAST_RESULT",
                    message=f"No data= payload in broadcast output: {stdout.strip()[:200]}",
                ),
            )
        try:
            payload: Any = json.loads(data_str)
        except json.JSONDecodeError as exc:
            return ControlResponse(
                id=request.id,
                ok=False,
                error=ControlError(
                    code="INVALID_RESPONSE",
                    message=f"Malformed JSON in broadcast data: {exc}",
                ),
            )
        if not isinstance(payload, dict):
            return ControlResponse(
                id=request.id,
                ok=False,
                error=ControlError(
                    code="INVALID_RESPONSE",
                    message="Expected JSON object in broadcast data",
                ),
            )
        return ControlResponse.from_dict(payload)

    async def pull_file(self, remote_path: str, local_path: str) -> str | None:
        dst = Path(local_path)
        dst.parent.mkdir(parents=True, exist_ok=True)
        rc, _stdout, stderr = await self._run_adb(
            [*self._base_cmd(), "pull", remote_path, str(dst)]
        )
        if rc != 0:
            LOGGER.warning("adb pull %s failed: %s", remote_path, stderr.strip())
            return None
        return str(dst)


_CEVLON_GET_PATHS: dict[str, str] = {
    "ping": "/api/v1/info",
    "version": "/api/v1/info",
    "info": "/api/v1/info",
    "vitals": "/api/v1/vitals",
    "apps": "/api/v1/apps",
    "processes": "/api/v1/processes",
    "ui_tree": "/api/v1/ui/tree",
    "logs": "/api/v1/logcat",
    "logcat": "/api/v1/logcat",
    "crash_check": "/api/v1/qa/crash_check",
    "perf_profile": "/api/v1/qa/perf_profile",
}

_CEVLON_POST_PATHS: dict[str, str] = {
    "shell": "/api/v1/shell",
    "key": "/api/v1/remote/key",
    "text": "/api/v1/remote/text",
    "tap": "/api/v1/remote/tap",
    "swipe": "/api/v1/remote/swipe",
    "ui_action": "/api/v1/ui/action",
    "wait_for_node": "/api/v1/qa/wait_for_node",
    "launch_intent": "/api/v1/qa/launch_intent",
    "app_reset": "/api/v1/qa/app_reset",
    "app_permissions": "/api/v1/qa/app_permissions",
    "screen_record": "/api/v1/qa/screen_record",
}


class CevlonTransport:
    """HTTP transport targeting the Cevlon Companion Server (:8765)."""

    def __init__(
        self,
        *,
        url: str | None = None,
        token: str | None = None,
        timeout: float = 30.0,
    ) -> None:
        self._explicit_url = url
        self._explicit_token = token
        self._timeout = timeout

    def _resolve_endpoint(self) -> tuple[str, str]:
        base = (
            self._explicit_url
            or os.environ.get("CEVLON_URL")
            or os.environ.get("FASERF_CONTROL_URL")
            or "http://127.0.0.1:8765"
        ).rstrip("/")
        token = (
            self._explicit_token
            or os.environ.get("CEVLON_TOKEN")
            or os.environ.get("FASERF_CONTROL_TOKEN")
            or ""
        )
        return base, token

    def _headers(self, token: str) -> dict[str, str]:
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = f"Bearer {token}"
        return headers

    def _resolve_route(self, request: ControlRequest) -> tuple[str, str, dict[str, Any]]:
        cmd = request.cmd
        args = dict(request.args or {})
        if cmd in _CEVLON_GET_PATHS:
            return "GET", _CEVLON_GET_PATHS[cmd], args
        if cmd in _CEVLON_POST_PATHS:
            return "POST", _CEVLON_POST_PATHS[cmd], args
        if cmd.startswith("/"):
            method = str(args.pop("method", "POST")).upper()
            return method, cmd, args
        return "POST", f"/api/v1/{cmd}", args

    async def send(self, request: ControlRequest) -> ControlResponse:
        base, token = self._resolve_endpoint()
        method, path, args = self._resolve_route(request)
        target = f"{base}{path}"
        timeout = aiohttp.ClientTimeout(total=self._timeout)
        headers = self._headers(token)
        async with aiohttp.ClientSession(timeout=timeout) as session:
            req_ctx = (
                session.get(target, params=args or None, headers=headers)
                if method == "GET"
                else session.post(target, json=args, headers=headers)
            )
            async with req_ctx as resp:
                text = await resp.text(encoding="utf-8")
                try:
                    payload = json.loads(text)
                except json.JSONDecodeError as exc:
                    return ControlResponse(
                        id=request.id,
                        ok=False,
                        error=ControlError(
                            code="INVALID_RESPONSE",
                            message=f"HTTP {resp.status}: non-JSON body ({exc})",
                        ),
                    )
                if not isinstance(payload, dict):
                    return ControlResponse(
                        id=request.id,
                        ok=False,
                        error=ControlError(
                            code="INVALID_RESPONSE",
                            message=f"HTTP {resp.status}: expected JSON object",
                        ),
                    )
                ok = bool(payload.get("ok", resp.status < 400)) and resp.status < 400
                err = (
                    None
                    if ok
                    else ControlError(
                        code=f"HTTP_{resp.status}",
                        message=str(payload.get("error") or f"HTTP {resp.status}"),
                    )
                )
                return ControlResponse(id=request.id, ok=ok, data=payload, error=err)

    async def pull_file(self, remote_path: str, local_path: str) -> str | None:
        base, token = self._resolve_endpoint()
        timeout = aiohttp.ClientTimeout(total=self._timeout)
        async with (
            aiohttp.ClientSession(timeout=timeout) as session,
            session.get(
                f"{base}/api/v1/files/download",
                params={"path": remote_path},
                headers=self._headers(token),
            ) as resp,
        ):
            if resp.status >= 400:
                LOGGER.warning("cevlon pull %s failed: HTTP %s", remote_path, resp.status)
                return None
            dst = Path(local_path)
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_bytes(await resp.read())
            return str(dst)

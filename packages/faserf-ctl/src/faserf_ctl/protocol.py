"""Core app-control-core protocol models, client, and JSON path utilities."""

from __future__ import annotations

import json
import logging
import tempfile
import uuid
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Protocol, runtime_checkable

LOGGER = logging.getLogger(__name__)


class ControlProtocolError(RuntimeError):
    """Raised when a control transport or remote target returns an error."""

    def __init__(self, code: str, message: str) -> None:
        super().__init__(f"{code}: {message}")
        self.code = code
        self.message = message


@dataclass(frozen=True, slots=True)
class ControlError:
    """Structured error returned inside a ControlResponse."""

    code: str
    message: str

    @classmethod
    def from_dict(cls, payload: dict[str, Any]) -> ControlError:
        return cls(
            code=str(payload.get("code", "INTERNAL_ERROR")),
            message=str(payload.get("message", "")),
        )

    def to_dict(self) -> dict[str, str]:
        return {"code": self.code, "message": self.message}


@dataclass(frozen=True, slots=True)
class ControlRequest:
    """Outgoing control command envelope."""

    id: str
    cmd: str
    args: dict[str, Any] = field(default_factory=dict)

    def to_dict(self) -> dict[str, Any]:
        return {"id": self.id, "cmd": self.cmd, "args": self.args}


@dataclass(frozen=True, slots=True)
class ControlResponse:
    """Incoming control response envelope."""

    id: str
    ok: bool
    data: Any = None
    error: ControlError | None = None

    @classmethod
    def from_dict(cls, payload: dict[str, Any]) -> ControlResponse:
        raw_err = payload.get("error")
        err = ControlError.from_dict(raw_err) if isinstance(raw_err, dict) else None
        return cls(
            id=str(payload.get("id", "")),
            ok=bool(payload.get("ok", False)),
            data=payload.get("data"),
            error=err,
        )

    def to_dict(self) -> dict[str, Any]:
        return {
            "id": self.id,
            "ok": self.ok,
            "data": self.data,
            "error": self.error.to_dict() if self.error is not None else None,
        }


@runtime_checkable
class ControlTransport(Protocol):
    """Async transport interface implemented by Desktop HTTP and Android ADB backends."""

    async def send(self, request: ControlRequest) -> ControlResponse:
        """Send a control request and return the parsed response."""

    async def pull_file(self, remote_path: str, local_path: str) -> str | None:
        """Optional file retrieval for large artifacts (screenshots/dumps)."""


class ControlClient:
    """High-level async client for invoking app-control-core commands."""

    def __init__(self, transport: ControlTransport) -> None:
        self._transport = transport

    @property
    def transport(self) -> ControlTransport:
        return self._transport

    async def send(
        self,
        cmd: str,
        args: dict[str, Any] | None = None,
        *,
        req_id: str | None = None,
        raise_on_error: bool = False,
    ) -> ControlResponse:
        request = ControlRequest(
            id=req_id or uuid.uuid4().hex[:12],
            cmd=cmd,
            args=dict(args) if args else {},
        )
        response = await self._transport.send(request)
        if (
            response.ok
            and isinstance(response.data, dict)
            and response.data.get("spilled") is True
            and isinstance(response.data.get("path"), str)
        ):
            response = await self._unwrap_spilled(response)
        if raise_on_error and not response.ok:
            code = response.error.code if response.error else "UNKNOWN_ERROR"
            msg = response.error.message if response.error else "Command failed"
            raise ControlProtocolError(code, msg)
        return response

    async def _unwrap_spilled(self, response: ControlResponse) -> ControlResponse:
        remote_path = str(response.data["path"])
        try:
            with tempfile.TemporaryDirectory(prefix="faserf_ctl_spill_") as tmp_dir:
                local_path = str(Path(tmp_dir) / "response.json")
                pulled = await self._transport.pull_file(remote_path, local_path)
                if not pulled:
                    LOGGER.warning("Could not pull spilled response %s", remote_path)
                    return response
                raw = json.loads(Path(pulled).read_text(encoding="utf-8"))
                if isinstance(raw, dict):
                    return ControlResponse.from_dict(raw)
        except Exception as exc:
            LOGGER.warning("Failed to unwrap spilled response %s: %s", remote_path, exc)
        return response

    async def ping(self) -> ControlResponse:
        return await self.send("ping")

    async def version(self) -> ControlResponse:
        return await self.send("version")

    async def manifest(self) -> ControlResponse:
        return await self.send("manifest")

    async def routes_list(self) -> ControlResponse:
        return await self.send("routes.list")

    async def navigate(self, route: str, sub: str | None = None) -> ControlResponse:
        args: dict[str, Any] = {"route": route}
        if sub:
            args["sub"] = sub
        return await self.send("navigate", args)

    async def back(self) -> ControlResponse:
        return await self.send("back")

    async def settings_list(self) -> ControlResponse:
        return await self.send("settings.list")

    async def settings_get(self, key: str) -> ControlResponse:
        return await self.send("settings.get", {"key": key})

    async def settings_set(self, key: str, value: Any) -> ControlResponse:
        return await self.send("settings.set", {"key": key, "value": value})

    async def settings_reset(self, key: str | None = None) -> ControlResponse:
        args: dict[str, Any] = {"key": key} if key else {}
        return await self.send("settings.reset", args)

    async def actions_list(self) -> ControlResponse:
        return await self.send("actions.list")

    async def action(
        self, action_id: str, args: dict[str, Any] | None = None
    ) -> ControlResponse:
        return await self.send("action", {"id": action_id, "args": args or {}})

    async def state(self, scope: str = "all") -> ControlResponse:
        return await self.send("state", {"scope": scope})

    async def wait(
        self,
        *,
        scope: str = "all",
        path: str,
        equals: Any,
        timeout_ms: int = 5000,
    ) -> ControlResponse:
        return await self.send(
            "wait",
            {
                "scope": scope,
                "path": path,
                "equals": equals,
                "timeoutMs": timeout_ms,
            },
        )

    async def snapshot(self, path: str | None = None) -> ControlResponse:
        args: dict[str, Any] = {"path": path} if path else {}
        return await self.send("snapshot", args)

    async def logs(self, tail: int = 100, level: str | None = None) -> ControlResponse:
        args: dict[str, Any] = {"tail": tail}
        if level:
            args["level"] = level
        return await self.send("logs", args)


def resolve_json_path(root: Any, path: str) -> tuple[bool, Any]:
    """Resolve a dot-separated path against nested dicts and lists.

    Also matches flat dotted dictionary keys (e.g. ``settings.theme.mode`` when
    ``settings`` contains key ``"theme.mode"``). Returns ``(found, value)``.
    """
    if not path:
        return True, root
    segments = path.split(".")
    current: Any = root
    idx_seg = 0
    while idx_seg < len(segments):
        segment = segments[idx_seg]
        if isinstance(current, dict):
            if segment in current:
                current = current[segment]
                idx_seg += 1
                continue
            remainder = ".".join(segments[idx_seg:])
            if remainder in current:
                return True, current[remainder]
            return False, None
        if isinstance(current, list):
            if not segment.isdigit():
                return False, None
            idx = int(segment)
            if idx < 0 or idx >= len(current):
                return False, None
            current = current[idx]
            idx_seg += 1
        else:
            return False, None
    return True, current

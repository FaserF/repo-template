"""Tests for faserf_ctl.protocol."""

from __future__ import annotations

from typing import Any

import pytest
from faserf_ctl.protocol import (
    ControlClient,
    ControlError,
    ControlProtocolError,
    ControlRequest,
    ControlResponse,
    resolve_json_path,
)


class FakeTransport:
    def __init__(self) -> None:
        self.requests: list[ControlRequest] = []
        self.next_response: ControlResponse | None = None

    async def send(self, request: ControlRequest) -> ControlResponse:
        self.requests.append(request)
        if self.next_response is not None:
            return self.next_response
        return ControlResponse(
            id=request.id, ok=True, data={"cmd": request.cmd, "args": request.args}
        )

    async def pull_file(self, remote_path: str, local_path: str) -> str | None:
        return local_path


@pytest.mark.asyncio
async def test_client_commands_and_error_raising() -> None:
    transport = FakeTransport()
    client = ControlClient(transport)

    resp = await client.navigate("settings", sub="theme")
    assert resp.ok
    assert transport.requests[-1].cmd == "navigate"
    assert transport.requests[-1].args == {"route": "settings", "sub": "theme"}

    await client.settings_set("theme.mode", "oled")
    assert transport.requests[-1].args == {"key": "theme.mode", "value": "oled"}

    await client.wait(scope="player", path="playing", equals=True, timeout_ms=2500)
    assert transport.requests[-1].args == {
        "scope": "player",
        "path": "playing",
        "equals": True,
        "timeoutMs": 2500,
    }

    transport.next_response = ControlResponse(
        id="e1",
        ok=False,
        error=ControlError(code="TIMEOUT", message="expired"),
    )
    with pytest.raises(ControlProtocolError, match="TIMEOUT"):
        await client.send("ping", raise_on_error=True)


def test_resolve_json_path() -> None:
    data: dict[str, Any] = {"a": {"items": [{"name": "first"}, {"name": "second"}]}}
    assert resolve_json_path(data, "a.items.1.name") == (True, "second")
    assert resolve_json_path(data, "a.items.9.name") == (False, None)
    assert resolve_json_path(data, "a.missing") == (False, None)
    assert resolve_json_path(data, "") == (True, data)


@pytest.mark.asyncio
async def test_client_unwraps_spilled_response(tmp_path: Any) -> None:
    import json

    class SpillingTransport(FakeTransport):
        async def pull_file(self, remote_path: str, local_path: str) -> str | None:
            payload = {"id": "s1", "ok": True, "data": {"language": "de", "theme": "dark"}}
            with open(local_path, "w", encoding="utf-8") as fh:
                json.dump(payload, fh)
            return local_path

    transport = SpillingTransport()
    transport.next_response = ControlResponse(
        id="s1",
        ok=True,
        data={"spilled": True, "path": "/storage/emulated/0/control/s1.json", "bytes": 24000},
    )
    client = ControlClient(transport)
    resp = await client.state("settings")
    assert resp.ok
    assert resp.data == {"language": "de", "theme": "dark"}

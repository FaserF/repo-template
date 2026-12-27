"""Tests for DesktopTransport and AdbTransport."""

from __future__ import annotations

import base64
import json
from pathlib import Path
from typing import Any

import pytest
from aiohttp import web
from faserf_ctl.protocol import ControlRequest
from faserf_ctl.transports import (
    AdbTransport,
    CevlonTransport,
    DesktopTransport,
    parse_broadcast_data,
)


@pytest.mark.asyncio
async def test_desktop_transport_reads_control_json_and_sends_bearer(
    tmp_path: Path,
) -> None:
    received_headers: dict[str, str] = {}
    received_body: dict[str, Any] = {}

    async def handle_control(request: web.Request) -> web.Response:
        received_headers["auth"] = request.headers.get("Authorization", "")
        received_body.update(await request.json())
        return web.json_response(
            {"id": received_body["id"], "ok": True, "data": {"pong": True}}
        )

    app = web.Application()
    app.router.add_post("/control", handle_control)
    runner = web.AppRunner(app)
    await runner.setup()
    site = web.TCPSite(runner, "127.0.0.1", 0)
    await site.start()
    try:
        sockets = site._server.sockets  # type: ignore[union-attr]
        port = sockets[0].getsockname()[1]
        cfg = tmp_path / "control.json"
        cfg.write_text(
            json.dumps({"port": port, "token": "secret-tok"}), encoding="utf-8"
        )

        transport = DesktopTransport(control_file=cfg)
        resp = await transport.send(ControlRequest(id="r1", cmd="ping"))
        assert resp.ok
        assert resp.data == {"pong": True}
        assert received_headers["auth"] == "Bearer secret-tok"
        assert received_body["cmd"] == "ping"
    finally:
        await runner.cleanup()


@pytest.mark.asyncio
async def test_adb_transport_encodes_base64_and_parses_result(
    monkeypatch: pytest.MonkeyPatch, tmp_path: Path
) -> None:
    captured_argv: list[list[str]] = []

    async def fake_run_adb(self: AdbTransport, argv: list[str]) -> tuple[int, str, str]:
        captured_argv.append(argv)
        if "broadcast" in argv:
            payload = json.dumps({"id": "a1", "ok": True, "data": {"route": "cinema"}})
            return (
                0,
                f'Broadcasting: Intent {{ act=app.flick.tv.CONFIG_CMD }}\nBroadcast completed: result=0, data="{payload}"\n',
                "",
            )
        if "pull" in argv:
            Path(argv[-1]).write_bytes(b"PNGDATA")
            return 0, "1 file pulled", ""
        return 1, "", "unexpected"

    monkeypatch.setattr(AdbTransport, "_run_adb", fake_run_adb)
    transport = AdbTransport(serial="127.0.0.1:5555", package="app.flick.tv")
    resp = await transport.send(
        ControlRequest(id="a1", cmd="navigate", args={"route": "cinema"})
    )

    assert resp.ok
    assert resp.data == {"route": "cinema"}
    argv = captured_argv[0]
    assert argv[:3] == ["adb", "-s", "127.0.0.1:5555"]
    assert "app.flick.tv/app.flick.tv.FaserfConfigReceiver" in argv
    encoded = argv[argv.index("json") + 1]
    decoded = json.loads(base64.b64decode(encoded).decode("utf-8"))
    assert decoded["cmd"] == "navigate"

    pulled = await transport.pull_file(
        "/data/local/tmp/snap.png", str(tmp_path / "snap.png")
    )
    assert pulled is not None
    assert Path(pulled).read_bytes() == b"PNGDATA"


def test_parse_broadcast_data() -> None:
    out = 'Broadcast completed: result=0, data="{"id":"1","ok":true}"'
    assert parse_broadcast_data(out) == '{"id":"1","ok":true}'
    assert parse_broadcast_data("Broadcast completed: result=0") is None


@pytest.mark.asyncio
async def test_cevlon_transport_routes_and_pull(tmp_path: Path) -> None:
    seen: list[tuple[str, str, str]] = []

    async def handle_info(request: web.Request) -> web.Response:
        seen.append(("GET", request.path, request.headers.get("Authorization", "")))
        return web.json_response({"ok": True, "device_id": "virtual_android"})

    async def handle_shell(request: web.Request) -> web.Response:
        body = await request.json()
        seen.append(("POST", request.path, body.get("command", "")))
        return web.json_response({"ok": True, "stdout": "komodo"})

    async def handle_download(request: web.Request) -> web.Response:
        seen.append(("GET", request.path, request.query.get("path", "")))
        return web.Response(body=b"SNAPBYTES", content_type="application/octet-stream")

    app = web.Application()
    app.router.add_get("/api/v1/info", handle_info)
    app.router.add_post("/api/v1/shell", handle_shell)
    app.router.add_get("/api/v1/files/download", handle_download)
    runner = web.AppRunner(app)
    await runner.setup()
    site = web.TCPSite(runner, "127.0.0.1", 0)
    await site.start()
    try:
        port = site._server.sockets[0].getsockname()[1]  # type: ignore[union-attr]
        transport = CevlonTransport(url=f"http://127.0.0.1:{port}", token="tok-123")
        info = await transport.send(ControlRequest(id="c1", cmd="ping"))
        assert info.ok
        assert info.data == {"ok": True, "device_id": "virtual_android"}

        sh = await transport.send(
            ControlRequest(id="c2", cmd="shell", args={"command": "getprop ro.product.device"})
        )
        assert sh.ok
        assert sh.data == {"ok": True, "stdout": "komodo"}

        dst = await transport.pull_file("Download/snap.png", str(tmp_path / "snap.png"))
        assert dst is not None
        assert Path(dst).read_bytes() == b"SNAPBYTES"
        assert seen == [
            ("GET", "/api/v1/info", "Bearer tok-123"),
            ("POST", "/api/v1/shell", "getprop ro.product.device"),
            ("GET", "/api/v1/files/download", "Download/snap.png"),
        ]
    finally:
        await runner.cleanup()

"""Low-latency Virtual Android PWA backend (persistent adb input pipe + frames/scrcpy)."""

from __future__ import annotations

import asyncio
import io
import logging
import os
import re
import shlex
import socket
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Any

from fastapi import FastAPI, WebSocket, WebSocketDisconnect
from fastapi.responses import FileResponse, JSONResponse, Response
from PIL import Image

logging.basicConfig(level=logging.INFO)
_LOGGER = logging.getLogger("android-pwa")

ADB_TARGET = os.environ.get("ADB_TARGET", "virtual-android:5555").strip()
SCRCPY_JAR_LOCAL = Path("/opt/pwa/scrcpy-server.jar")
SCRCPY_JAR_REMOTE = "/data/local/tmp/scrcpy-server.jar"
STATIC_DIR = Path("/opt/pwa/static")
LOCAL_FORWARD_PORT = 27183

_ALLOWED_KEYS = {
    "BACK": "KEYCODE_BACK",
    "HOME": "KEYCODE_HOME",
    "APP_SWITCH": "KEYCODE_APP_SWITCH",
    "POWER": "KEYCODE_POWER",
    "WAKEUP": "KEYCODE_WAKEUP",
    "ENTER": "KEYCODE_ENTER",
    "DEL": "KEYCODE_DEL",
    "VOLUME_UP": "KEYCODE_VOLUME_UP",
    "VOLUME_DOWN": "KEYCODE_VOLUME_DOWN",
}

_SIZE_RE = re.compile(r"(\d{3,5})x(\d{3,5})")
_PNG_MAGIC = b"\x89PNG\r\n\x1a\n"

_state: dict[str, Any] = {
    "adb_connected": False,
    "width": 1080,
    "height": 2400,
    "scrcpy_pushed": False,
    "stream_mode": "frames",
}
_frame_lock = asyncio.Lock()
_touch_active_until: float = 0.0


class _InputBridge:
    """Persistent adb shell stdin pipe for low-latency touch/key injection."""

    def __init__(self) -> None:
        self._proc: asyncio.subprocess.Process | None = None
        self._lock = asyncio.Lock()

    @property
    def connected(self) -> bool:
        return self._proc is not None and self._proc.returncode is None and self._proc.stdin is not None

    async def _ensure_started(self) -> bool:
        if self.connected:
            return True
        await self.close()
        try:
            self._proc = await asyncio.create_subprocess_exec(
                "adb", "-s", ADB_TARGET, "shell", "-T",
                stdin=asyncio.subprocess.PIPE,
                stdout=asyncio.subprocess.DEVNULL,
                stderr=asyncio.subprocess.DEVNULL,
            )
            return True
        except Exception as err:
            _LOGGER.warning("Input bridge spawn failed: %s", err)
            self._proc = None
            return False

    async def send(self, command_line: str) -> bool:
        async with self._lock:
            for _ in range(2):
                if not await self._ensure_started():
                    return False
                try:
                    assert self._proc is not None and self._proc.stdin is not None
                    self._proc.stdin.write((command_line.strip() + "\n").encode("utf-8"))
                    await asyncio.wait_for(self._proc.stdin.drain(), timeout=1.5)
                    return True
                except Exception as err:
                    _LOGGER.debug("Input pipe write failed, reconnecting: %s", err)
                    await self.close()
            return False

    async def close(self) -> None:
        if self._proc is not None:
            try:
                if self._proc.returncode is None:
                    self._proc.kill()
                    await self._proc.wait()
            except Exception as err:
                _LOGGER.debug("Input bridge close failed: %s", err)
            self._proc = None


_input_bridge = _InputBridge()


async def _run_adb(*args: str, timeout: float = 10.0) -> tuple[int, bytes, bytes]:
    proc = await asyncio.create_subprocess_exec(
        "adb",
        *args,
        stdout=asyncio.subprocess.PIPE,
        stderr=asyncio.subprocess.PIPE,
    )
    try:
        out, err = await asyncio.wait_for(proc.communicate(), timeout=timeout)
        return proc.returncode or 0, out, err
    except TimeoutError:
        proc.kill()
        await proc.wait()
        return 124, b"", b"timeout"


async def _ensure_adb() -> bool:
    rc, out, _ = await _run_adb("connect", ADB_TARGET, timeout=8.0)
    txt = out.decode("utf-8", errors="ignore").lower()
    connected = rc == 0 and ("connected to" in txt or "already connected" in txt)
    _state["adb_connected"] = connected
    if connected:
        rc_sz, out_sz, _ = await _run_adb("-s", ADB_TARGET, "shell", "wm", "size", timeout=5.0)
        if rc_sz == 0:
            matches = _SIZE_RE.findall(out_sz.decode("utf-8", errors="ignore"))
            if matches:
                w, h = matches[-1]
                _state["width"], _state["height"] = int(w), int(h)
        if not _state["scrcpy_pushed"] and SCRCPY_JAR_LOCAL.is_file():
            rc_p, _, _ = await _run_adb(
                "-s", ADB_TARGET, "push", str(SCRCPY_JAR_LOCAL), SCRCPY_JAR_REMOTE, timeout=15.0
            )
            _state["scrcpy_pushed"] = rc_p == 0
    return connected


async def _adb_keepalive_loop() -> None:
    while True:
        try:
            await _ensure_adb()
        except Exception as err:
            _LOGGER.warning("ADB keepalive error: %s", err)
        await asyncio.sleep(10)


async def _capture_jpeg(max_width: int = 720, quality: int = 66) -> bytes | None:
    async with _frame_lock:
        rc, raw_bytes, _ = await _run_adb("-s", ADB_TARGET, "exec-out", "screencap", "-p", timeout=6.0)
    if rc != 0 or not raw_bytes:
        return None
    idx = raw_bytes.find(_PNG_MAGIC)
    if idx < 0:
        return None
    png_bytes = raw_bytes[idx:]
    try:
        with Image.open(io.BytesIO(png_bytes)) as img:
            rgb = img.convert("RGB")
            if max_width > 0 and rgb.width > max_width:
                ratio = max_width / float(rgb.width)
                rgb = rgb.resize((max_width, int(rgb.height * ratio)), Image.Resampling.BILINEAR)
            buf = io.BytesIO()
            rgb.save(buf, format="JPEG", quality=quality, optimize=False)
            return buf.getvalue()
    except Exception as err:
        _LOGGER.debug("Frame encode failed: %s", err)
        return None


def _escape_android_text(text: str) -> str:
    out = []
    for ch in text:
        if ch == " ":
            out.append("%s")
        elif ch in ("'", '"', "\\", "&", "|", ";", "(", ")", "<", ">", "$", "`", "!", "*", "?", "[", "]", "~", "#"):
            out.append("\\" + ch)
        elif 32 <= ord(ch) < 127:
            out.append(ch)
    return "".join(out)


@asynccontextmanager
async def lifespan(_app: FastAPI):
    task = asyncio.create_task(_adb_keepalive_loop())
    await _ensure_adb()
    yield
    task.cancel()
    await _input_bridge.close()


app = FastAPI(title="Virtual Android PWA", lifespan=lifespan)


@app.api_route("/api/health", methods=["GET", "HEAD"])
async def health() -> JSONResponse:
    return JSONResponse(
        {
            "ok": bool(_state["adb_connected"]),
            "adb_target": ADB_TARGET,
            "adb_connected": bool(_state["adb_connected"]),
            "width": _state["width"],
            "height": _state["height"],
            "scrcpy_jar_ready": SCRCPY_JAR_LOCAL.is_file(),
            "scrcpy_pushed": bool(_state["scrcpy_pushed"]),
            "stream_mode": _state["stream_mode"],
            "input_pipe_connected": _input_bridge.connected,
            "pwa_ready": True,
        }
    )


@app.get("/api/frame.jpg")
async def single_frame() -> Response:
    jpg = await _capture_jpeg(max_width=720, quality=72)
    if not jpg:
        return Response(status_code=503, content=b"Frame unavailable")
    return Response(content=jpg, media_type="image/jpeg", headers={"Cache-Control": "no-store"})


@app.websocket("/ws/frames")
async def ws_frames(ws: WebSocket) -> None:
    await ws.accept()
    _state["stream_mode"] = "frames"
    if not _state["adb_connected"]:
        await _ensure_adb()
    await _input_bridge.send("input keyevent KEYCODE_WAKEUP")
    try:
        while True:
            now = asyncio.get_running_loop().time()
            if now < _touch_active_until:
                await asyncio.sleep(min(0.06, _touch_active_until - now))
            t0 = asyncio.get_running_loop().time()
            jpg = await _capture_jpeg(max_width=720, quality=66)
            if jpg:
                await ws.send_bytes(jpg)
            elapsed = asyncio.get_running_loop().time() - t0
            await asyncio.sleep(max(0.05, 0.14 - elapsed))
    except (WebSocketDisconnect, asyncio.CancelledError):
        return
    except Exception as err:
        _LOGGER.debug("ws_frames closed: %s", err)


@app.websocket("/ws/video")
async def ws_video(ws: WebSocket) -> None:
    """Best-effort scrcpy-server v3.1 H.264 stream (client falls back to /ws/frames)."""
    await ws.accept()
    if not _state["scrcpy_pushed"]:
        await _ensure_adb()
    if not _state["scrcpy_pushed"]:
        await ws.close(code=1011, reason="scrcpy-server unavailable")
        return

    await _run_adb("-s", ADB_TARGET, "forward", f"tcp:{LOCAL_FORWARD_PORT}", "localabstract:scrcpy")
    cmd = (
        f"CLASSPATH={shlex.quote(SCRCPY_JAR_REMOTE)} "
        "app_process / com.genymobile.scrcpy.Server 3.1 "
        "video_codec=h264 max_size=1080 max_fps=30 video_bit_rate=2000000 "
        "audio=false control=false send_device_meta=false send_frame_meta=false "
        "raw_stream=true tunnel_forward=true"
    )
    proc = await asyncio.create_subprocess_exec(
        "adb", "-s", ADB_TARGET, "shell", cmd,
        stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE,
    )
    sock: socket.socket | None = None
    try:
        await asyncio.sleep(0.8)
        if proc.returncode is not None:
            await ws.close(code=1011, reason="scrcpy exited")
            return
        sock = socket.create_connection(("127.0.0.1", LOCAL_FORWARD_PORT), timeout=3.0)
        sock.setblocking(False)
        loop = asyncio.get_running_loop()
        got_first = False
        _state["stream_mode"] = "h264"
        while True:
            chunk = await asyncio.wait_for(loop.sock_recv(sock, 65536), timeout=3.5)
            if not chunk:
                break
            got_first = True
            await ws.send_bytes(chunk)
        if not got_first:
            await ws.close(code=1011, reason="no video bytes")
    except (WebSocketDisconnect, asyncio.CancelledError):
        return
    except Exception as err:
        _LOGGER.info("scrcpy H.264 stream fallback triggered: %s", err)
        try:
            await ws.close(code=1011, reason="fallback to frames")
        except Exception as close_err:
            _LOGGER.debug("WebSocket close failed during fallback: %s", close_err)
    finally:
        if sock is not None:
            sock.close()
        if proc.returncode is None:
            proc.kill()
            await proc.wait()
        await _run_adb("-s", ADB_TARGET, "forward", "--remove", f"tcp:{LOCAL_FORWARD_PORT}")


@app.websocket("/ws/control")
async def ws_control(ws: WebSocket) -> None:
    global _touch_active_until
    await ws.accept()
    try:
        while True:
            msg = await ws.receive_json()
            action = str(msg.get("type") or "")
            _touch_active_until = asyncio.get_running_loop().time() + 0.08
            if action == "tap":
                x, y = int(msg["x"]), int(msg["y"])
                await _input_bridge.send(f"input tap {x} {y}")
            elif action == "swipe":
                x1, y1 = int(msg["x1"]), int(msg["y1"])
                x2, y2 = int(msg["x2"]), int(msg["y2"])
                dur = max(60, min(int(msg.get("duration_ms", 220)), 1800))
                await _input_bridge.send(f"input swipe {x1} {y1} {x2} {y2} {dur}")
            elif action == "long_press":
                x, y = int(msg["x"]), int(msg["y"])
                dur = max(400, min(int(msg.get("duration_ms", 650)), 2000))
                await _input_bridge.send(f"input swipe {x} {y} {x} {y} {dur}")
            elif action == "key":
                code = _ALLOWED_KEYS.get(str(msg.get("key") or "").upper())
                if code:
                    await _input_bridge.send(f"input keyevent {code}")
            elif action == "text":
                raw = str(msg.get("text") or "")
                escaped = _escape_android_text(raw)
                if escaped:
                    await _input_bridge.send(f"input text {escaped}")
    except (WebSocketDisconnect, asyncio.CancelledError):
        return
    except Exception as err:
        _LOGGER.debug("ws_control error: %s", err)


@app.api_route("/", methods=["GET", "HEAD"])
async def index() -> FileResponse:
    return FileResponse(STATIC_DIR / "index.html", media_type="text/html; charset=utf-8")


@app.api_route("/manifest.json", methods=["GET", "HEAD"])
async def manifest() -> FileResponse:
    return FileResponse(
        STATIC_DIR / "manifest.json",
        media_type="application/manifest+json; charset=utf-8",
        headers={"Cache-Control": "no-cache"},
    )


@app.api_route("/sw.js", methods=["GET", "HEAD"])
async def service_worker() -> FileResponse:
    return FileResponse(
        STATIC_DIR / "sw.js",
        media_type="application/javascript; charset=utf-8",
        headers={"Service-Worker-Allowed": "/", "Cache-Control": "no-cache"},
    )


@app.api_route("/{filename}", methods=["GET", "HEAD"])
async def static_file(filename: str) -> Response:
    base_real = os.path.realpath(STATIC_DIR)
    candidate_real = os.path.realpath(STATIC_DIR / filename)
    if not candidate_real.startswith(base_real + os.sep):
        return Response(status_code=404, content=b"Not found")
    safe = Path(candidate_real)
    if not safe.is_file():
        return Response(status_code=404, content=b"Not found")
    return FileResponse(safe)

"""Unit tests for faserf_addon_sdk.logging_utils."""

from __future__ import annotations

import asyncio
import importlib.util
import json
import logging
import sys
from pathlib import Path
from types import SimpleNamespace

import pytest

_ROOT = Path(__file__).resolve().parents[1]
_MOD_PATH = (
    _ROOT
    / "packages"
    / "faserf-addon-sdk"
    / "src"
    / "faserf_addon_sdk"
    / "logging_utils.py"
)


def _load_logging_utils():
    spec = importlib.util.spec_from_file_location("test_logging_utils_mod", _MOD_PATH)
    assert spec is not None and spec.loader is not None
    mod = importlib.util.module_from_spec(spec)
    sys.modules["test_logging_utils_mod"] = mod
    spec.loader.exec_module(mod)
    return mod


lu = _load_logging_utils()


def test_load_addon_log_config_precedence(tmp_path: Path) -> None:
    opts_file = tmp_path / "options.json"
    opts_file.write_text(
        json.dumps({"log_level": "warning", "log_format": "json"}),
        encoding="utf-8",
    )
    cfg = lu.load_addon_log_config(
        opts_file, env={"LOG_LEVEL": "error", "LOG_FORMAT": "text"}
    )
    assert cfg.level_name == "warning"
    assert cfg.log_format == "json"
    assert cfg.debug is False

    opts_file.write_text(
        json.dumps({"log_level": "info", "debug": True}), encoding="utf-8"
    )
    cfg_debug = lu.load_addon_log_config(opts_file, env={})
    assert cfg_debug.level_name == "debug"
    assert cfg_debug.debug is True

    cfg_env = lu.load_addon_log_config(
        tmp_path / "missing.json", env={"LOG_LEVEL": "error", "LOG_FORMAT": "json"}
    )
    assert cfg_env.level_name == "error"
    assert cfg_env.log_format == "json"


def test_ha_and_json_formatters_redact_secrets() -> None:
    record = logging.LogRecord(
        name="my-addon",
        level=logging.ERROR,
        pathname="app.py",
        lineno=10,
        msg="Login failed password=topsecret email=bob@example.com",
        args=(),
        exc_info=None,
    )
    record.trace_id = "req-42"

    ha_line = lu.HaLogFormatter("ha").format(record)
    assert "ERROR" in ha_line
    assert "[req-42]" in ha_line
    assert "topsecret" not in ha_line
    assert "bob@example.com" not in ha_line

    json_line = lu.HaLogFormatter("json").format(record)
    parsed = json.loads(json_line)
    assert parsed["level"] == "error"
    assert parsed["origin"] == "backend"
    assert parsed["trace_id"] == "req-42"
    assert "topsecret" not in parsed["message"]


def test_ring_buffer_and_asyncio_handler() -> None:
    buf = lu.RingBufferHandler(maxlen=20)
    logger = logging.getLogger("test_addon_ring")
    logger.handlers.clear()
    logger.addHandler(buf)
    logger.setLevel(logging.DEBUG)

    logger.error("boom", extra={"origin": "frontend", "trace_id": "abc"})
    assert len(buf.query(origin="frontend")) == 1
    assert buf.query(q="boom")[0]["trace_id"] == "abc"

    async def _run() -> None:
        loop = asyncio.get_running_loop()
        lu.install_asyncio_exception_handler(loop, logger)
        loop.call_exception_handler(
            {"message": "task blew up", "exception": RuntimeError("kaboom")}
        )

    asyncio.run(_run())
    errs = buf.query(q="task blew up")
    assert len(errs) == 1
    assert errs[0]["error_type"] == "RuntimeError"


@pytest.mark.asyncio
async def test_aiohttp_middleware_sets_trace_id_and_logs_5xx() -> None:
    logger = logging.getLogger("test_addon_mw")
    buf = lu.RingBufferHandler(maxlen=20)
    logger.handlers.clear()
    logger.addHandler(buf)
    logger.setLevel(logging.DEBUG)

    mw = lu.create_aiohttp_log_middleware(logger)
    req = {"trace_id": ""}

    class _FakeReq(dict):
        method = "GET"
        path = "/api/crash"
        headers: dict[str, str] = {}

    class _FakeResp:
        def __init__(self, status: int) -> None:
            self.status = status
            self.headers: dict[str, str] = {}

    fake_req = _FakeReq()
    _ = req
    resp = await mw(fake_req, lambda _r: _async_val(_FakeResp(502)))
    assert "X-Request-ID" in resp.headers
    assert len(buf.query(level="error")) == 1
    assert "502" in buf.query(level="error")[0]["message"]


async def _async_val(val: SimpleNamespace | object):
    return val

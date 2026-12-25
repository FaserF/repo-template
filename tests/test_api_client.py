# SPDX-License-Identifier: MIT
"""Unit tests for faserf_update_core HTTP caching, rate-limit guards, retries, and gh wrapper."""

from __future__ import annotations

import asyncio
import json
import subprocess
import sys
import time
from pathlib import Path
from types import SimpleNamespace

import pytest
from aiohttp import web
from aiohttp.test_utils import TestServer

UPDATE_CORE_SRC = (
    Path(__file__).resolve().parents[1] / "packages" / "faserf-update-core" / "src"
)
if str(UPDATE_CORE_SRC) not in sys.path:
    sys.path.insert(0, str(UPDATE_CORE_SRC))

from faserf_update_core import (  # noqa: E402
    CircuitOpenError,
    ConditionalHttpCache,
    RateLimitGuard,
    ResilientApiClient,
    run_gh,
    run_gh_json,
)
from faserf_update_core.rate_limit import parse_retry_after  # noqa: E402


def test_parse_retry_after_seconds() -> None:
    assert parse_retry_after("12") == 12.0
    assert parse_retry_after(" 2.5 ") == 2.5
    assert parse_retry_after("") is None
    assert parse_retry_after(None) is None


def test_rate_limit_guard_opens_circuit_and_recovers() -> None:
    guard = RateLimitGuard(
        min_interval_s=0.0, reserve_remaining=5, circuit_threshold=2, max_backoff_s=60.0
    )
    now = 1000.0
    assert (
        guard.record_response("api.example.test", 429, {"Retry-After": "10"}, now=now)
        == 10.0
    )
    assert guard.check_allowed("api.example.test", now=now) == 0.0
    assert (
        guard.record_response("api.example.test", 429, {"Retry-After": "10"}, now=now)
        == 10.0
    )
    with pytest.raises(CircuitOpenError):
        guard.check_allowed("api.example.test", now=now + 1.0)
    assert guard.check_allowed("api.example.test", now=now + 15.0) == 0.0
    guard.record_response(
        "api.example.test", 200, {"X-RateLimit-Remaining": "50"}, now=now + 15.0
    )
    assert guard.snapshot("api.example.test").remaining == 50


def test_resilient_client_sends_headers_and_uses_etag_304_cache() -> None:
    async def run() -> None:
        calls = 0
        seen_ua: list[str] = []
        seen_inm: list[str | None] = []

        app = web.Application()

        async def handle(req: web.Request) -> web.Response:
            nonlocal calls
            calls += 1
            seen_ua.append(req.headers.get("User-Agent", ""))
            inm = req.headers.get("If-None-Match")
            seen_inm.append(inm)
            if inm == '"v1"':
                return web.Response(status=304)
            return web.json_response({"value": 42}, headers={"ETag": '"v1"'})

        app.router.add_get("/item", handle)
        async with TestServer(app) as srv:
            url = str(srv.make_url("/item"))
            cache = ConditionalHttpCache(default_ttl_s=0.0)
            client = ResilientApiClient(user_agent="TestAgent/1.0", cache=cache)
            try:
                first = await client.request_cached("GET", url, ttl_s=0.0)
                assert first.json() == {"value": 42}
                second = await client.request_cached("GET", url, ttl_s=60.0)
                assert second.json() == {"value": 42}
                third = await client.request_cached("GET", url)
                assert third.json() == {"value": 42}
            finally:
                await client.close()

        assert calls == 2
        assert seen_ua == ["TestAgent/1.0", "TestAgent/1.0"]
        assert seen_inm == [None, '"v1"']

    asyncio.run(run())


def test_resilient_client_rejects_empty_user_agent() -> None:
    with pytest.raises(ValueError, match="user_agent"):
        ResilientApiClient(user_agent="   ")


def test_resilient_client_serves_stale_cache_when_circuit_open() -> None:
    async def run() -> None:
        cache = ConditionalHttpCache(default_ttl_s=0.0)
        guard = RateLimitGuard(circuit_threshold=1, max_backoff_s=30.0)
        url = "https://api.example.test/data"
        key = cache.build_key("GET", url)
        cache.put(
            key, url, 200, json.dumps({"ok": "stale"}), {"ETag": '"e1"'}, ttl_s=0.0
        )
        guard.record_response(
            "api.example.test", 429, {"Retry-After": "30"}, now=time.time()
        )
        client = ResilientApiClient(cache=cache, guard=guard)
        try:
            res = await client.request_cached("GET", url)
            assert res.json() == {"ok": "stale"}
        finally:
            await client.close()

    asyncio.run(run())


def test_run_gh_blocks_raw_api_by_default() -> None:
    with pytest.raises(ValueError, match="Raw `gh api` is disabled"):
        run_gh(["api", "repos/FaserF/repo-template"])


def test_run_gh_json_caches_results(monkeypatch: pytest.MonkeyPatch) -> None:
    calls = 0

    def fake_run(cmd: list[str], **_kwargs: object) -> SimpleNamespace:
        nonlocal calls
        calls += 1
        assert cmd[:3] == ["gh", "run", "list"]
        return SimpleNamespace(returncode=0, stdout='[{"id": 1}]', stderr="")

    monkeypatch.setattr(subprocess, "run", fake_run)
    cache = ConditionalHttpCache(default_ttl_s=60.0)
    first = run_gh_json(
        ["run", "list", "--json", "databaseId"], cache=cache, ttl_s=60.0
    )
    second = run_gh_json(
        ["run", "list", "--json", "databaseId"], cache=cache, ttl_s=60.0
    )
    assert first == second == [{"id": 1}]
    assert calls == 1
    cache.close()

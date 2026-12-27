"""Unit tests for universal release_cache, heartbeat_mutex, and addon_discovery modules."""

from __future__ import annotations

import asyncio
import json
import sys
from pathlib import Path
from unittest.mock import AsyncMock, MagicMock

import httpx
import pytest

REPO_ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-update-core" / "src"))
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-addon-sdk" / "src"))
sys.path.insert(0, str(REPO_ROOT / "packages" / "faserf-ha-templates" / "src"))

from faserf_addon_sdk.heartbeat_mutex import HeartbeatMutex  # noqa: E402
from faserf_addon_sdk.release_cache import ETagReleaseCache  # noqa: E402
from faserf_ha_templates.addon_discovery import (  # noqa: E402
    FASERF_EDGE_REPO_HASH,
    FASERF_STABLE_REPO_HASH,
    async_discover_ha_addon,
    async_find_supervisor_addons,
    build_addon_candidate_hosts,
    build_addon_slugs,
    classify_addon_channel,
)


def _mock_response(
    status_code: int, data: object = None, headers: dict[str, str] | None = None
) -> httpx.Response:
    return httpx.Response(
        status_code=status_code,
        headers=headers or {},
        content=b"" if status_code == 304 else json.dumps(data).encode("utf-8"),
    )


def test_etag_release_cache_304_ttl_and_cooldown(tmp_path: Path) -> None:
    cache_file = tmp_path / "etag.json"
    cache = ETagReleaseCache(cache_file, ttl_seconds=1800, force_cooldown_seconds=60)
    calls: list[dict[str, str]] = []

    async def handler(request: httpx.Request) -> httpx.Response:
        calls.append(dict(request.headers))
        if request.headers.get("if-none-match") == '"v1"':
            return _mock_response(304)
        return _mock_response(200, {"tag_name": "v1.0.0"}, headers={"ETag": '"v1"'})

    async def _run() -> None:
        transport = httpx.MockTransport(handler)
        async with httpx.AsyncClient(transport=transport) as client:
            url = "https://api.github.com/repos/foo/bar/releases/latest"
            first = await cache.fetch_json_dict(client, url, now=1000.0)
            assert first == {"tag_name": "v1.0.0"}
            assert len(calls) == 1
            assert "authorization" not in calls[0]

            # Within TTL -> served from cache without HTTP call
            second = await cache.fetch_json_dict(client, url, now=1200.0)
            assert second == {"tag_name": "v1.0.0"}
            assert len(calls) == 1

            # Force within 60s cooldown -> served from cache
            third = await cache.fetch_json_dict(client, url, force=True, now=1030.0)
            assert third == {"tag_name": "v1.0.0"}
            assert len(calls) == 1

            # After cooldown with force=True -> sends If-None-Match and handles 304
            fourth = await cache.fetch_json_dict(client, url, force=True, now=1100.0)
            assert fourth == {"tag_name": "v1.0.0"}
            assert len(calls) == 2
            assert calls[1].get("if-none-match") == '"v1"'

    asyncio.run(_run())
    assert cache_file.is_file()


def test_heartbeat_mutex_acquire_conflict_and_stale_reclaim(tmp_path: Path) -> None:
    lock_file = tmp_path / ".sync.lock"
    mutex = HeartbeatMutex(lock_file, stale_seconds=300, owner="test")

    acquired, data = mutex.acquire(source="cron", run_id="r1", now=1000.0)
    assert acquired is True
    assert data is not None and data["run_id"] == "r1"

    # Second acquire while fresh must fail
    acquired2, active = mutex.acquire(source="manual", run_id="r2", now=1100.0)
    assert acquired2 is False
    assert active is not None and active["run_id"] == "r1"

    # Heartbeat extends freshness
    assert mutex.heartbeat(now=1250.0) is True
    acquired3, _ = mutex.acquire(source="manual", run_id="r3", now=1500.0)
    assert acquired3 is False

    # Past stale_seconds -> auto-reclaimed
    acquired4, data4 = mutex.acquire(source="manual", run_id="r4", now=1600.0)
    assert acquired4 is True
    assert data4 is not None and data4["run_id"] == "r4"

    assert mutex.release() is True
    assert mutex.get_active_lock() is None


@pytest.mark.parametrize(
    ("slug", "expected"),
    [
        ("local_automorph", "local"),
        ("local-automorph", "local"),
        ("abc123_automorph-edge", "edge"),
        ("abc123_automorph_edge", "edge"),
        ("abc123_automorph", "stable"),
        ("abc123_other-addon", None),
    ],
)
def test_classify_addon_channel(slug: str, expected: str | None) -> None:
    assert classify_addon_channel(slug, "automorph") == expected


def test_async_discover_ha_addon_supervisor_and_fallback() -> None:
    def _ctx(status: int, payload: object) -> MagicMock:
        resp = MagicMock()
        resp.status = status
        resp.json = AsyncMock(return_value=payload)
        cm = MagicMock()
        cm.__aenter__ = AsyncMock(return_value=resp)
        cm.__aexit__ = AsyncMock(return_value=False)
        return cm

    session = MagicMock()

    def fake_get(url: str, **_kwargs: object) -> MagicMock:
        if url.endswith("/addons"):
            return _ctx(
                200,
                {
                    "data": {
                        "addons": [
                            {
                                "slug": "deadbeef_automorph",
                                "name": "AutoMorph",
                                "state": "started",
                                "version": "1.0.0",
                            },
                            {
                                "slug": "local_automorph",
                                "name": "AutoMorph Local",
                                "state": "started",
                                "version": "1.0.1",
                            },
                        ]
                    }
                },
            )
        if "/addons/local_automorph/info" in url:
            return _ctx(200, {"data": {"hostname": "local-automorph"}})
        if url == "http://local-automorph:8080/api/status":
            return _ctx(200, {"is_running": False})
        return _ctx(404, {})

    session.get.side_effect = fake_get

    async def _run() -> None:
        # Default (HA 2027.6+ safe): does NOT call Supervisor /addons endpoints
        called_urls: list[str] = []

        def tracking_get(url: str, **_kwargs: object) -> MagicMock:
            called_urls.append(url)
            return fake_get(url, **_kwargs)

        session.get.side_effect = tracking_get
        probed = await async_discover_ha_addon(
            session,
            "automorph",
            8080,
            supervisor_token="secret-tok",
        )
        assert probed is not None
        assert probed.source == "probe"
        assert probed.base_url == "http://local-automorph:8080"
        assert not any("/addons" in u for u in called_urls)

        # Opt-in Supervisor API (non-Core add-on-scoped token only)
        found = await async_discover_ha_addon(
            session,
            "automorph",
            8080,
            supervisor_token="secret-tok",
            allow_supervisor_api=True,
        )
        assert found is not None
        assert found.slug == "local_automorph"
        assert found.channel == "local"
        assert found.base_url == "http://local-automorph:8080"

    asyncio.run(_run())


def test_build_addon_slugs_and_candidate_hosts_priority() -> None:
    slugs = build_addon_slugs("traderepublic")
    assert slugs == (
        "local_traderepublic",
        f"{FASERF_EDGE_REPO_HASH}_traderepublic",
        f"{FASERF_STABLE_REPO_HASH}_traderepublic",
    )
    hosts = build_addon_candidate_hosts("traderepublic", extra_hosts=["custom-tr"])
    assert hosts[0] == "custom-tr"
    assert hosts.index("local-traderepublic") < hosts.index("edfe50eb-traderepublic")
    assert hosts.index("edfe50eb-traderepublic") < hosts.index("605cee21-traderepublic")
    assert hosts.index("605cee21-traderepublic") < hosts.index("127.0.0.1")
    assert classify_addon_channel("edfe50eb_traderepublic", "traderepublic") == "edge"
    assert classify_addon_channel("edfe50eb-traderepublic", "traderepublic") == "edge"
    assert classify_addon_channel("605cee21_traderepublic", "traderepublic") == "stable"
    assert classify_addon_channel("local_traderepublic", "traderepublic") == "local"


def test_async_find_supervisor_addons_uses_hassio_api() -> None:
    fake_hassio = MagicMock()
    fake_hassio.get_apps_list = AsyncMock(
        return_value=[
            {"slug": "605cee21_traderepublic", "name": "TR Stable", "state": "started", "version": "3.3.1"},
            {"slug": "edfe50eb_traderepublic", "name": "TR Edge", "state": "stopped", "version": "3.3.2"},
        ]
    )
    fake_hassio.hostname_from_addon_slug = lambda s: s.replace("_", "-")

    async def _run() -> None:
        with pytest.MonkeyPatch.context() as mp:
            fake_comp = MagicMock()
            fake_comp.hassio = fake_hassio
            mp.setitem(sys.modules, "homeassistant.components", fake_comp)
            mp.setitem(sys.modules, "homeassistant.components.hassio", fake_hassio)
            found = await async_find_supervisor_addons(MagicMock(), "traderepublic", 8095)
            assert [a.slug for a in found] == ["605cee21_traderepublic", "edfe50eb_traderepublic"]
            assert found[0].channel == "stable"
            assert found[0].host == "605cee21-traderepublic"
            assert found[0].source == "hassio"
            assert found[1].channel == "edge"
            assert found[1].state == "stopped"

    asyncio.run(_run())


def test_async_discover_ha_addon_parallel_respects_priority() -> None:
    def _ctx(status: int) -> MagicMock:
        resp = MagicMock()
        resp.status = status
        cm = MagicMock()
        cm.__aenter__ = AsyncMock(return_value=resp)
        cm.__aexit__ = AsyncMock(return_value=False)
        return cm

    session = MagicMock()

    def fake_get(url: str, **_kwargs: object) -> MagicMock:
        if url in (
            "http://605cee21-traderepublic:8095/api/health",
            "http://edfe50eb-traderepublic:8095/api/health",
        ):
            return _ctx(200)
        return _ctx(404)

    session.get.side_effect = fake_get

    async def _run() -> None:
        found = await async_discover_ha_addon(
            session,
            "traderepublic",
            8095,
            health_paths=("/api/health", "/api/v1/status"),
            parallel=True,
        )
        assert found is not None
        assert found.host == "edfe50eb-traderepublic"
        assert found.channel == "edge"

    asyncio.run(_run())

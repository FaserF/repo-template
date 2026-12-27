"""Unit tests for JellyfinUpdateProvider (multi-server, 4-part versions, restart flow)."""

from __future__ import annotations

from typing import Any

import pytest
from faserf_update_core import (
    CATEGORY_JELLYFIN,
    JellyfinServerConfig,
    JellyfinUpdateProvider,
    JellyfinUpdateProviderConfig,
)


def _sample_plugins() -> list[dict[str, Any]]:
    return [
        {
            "Id": "11111111-2222-3333-4444-555555555555",
            "Name": "Intro Skipper",
            "Version": "0.1.9.0",
            "Status": "Active",
        },
        {
            "Id": "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee",
            "Name": "StreamHub",
            "Version": "1.2.3.0",
            "Status": "Restart",
        },
        {
            "Id": "99999999-8888-7777-6666-555555555555",
            "Name": "Skip Me",
            "Version": "1.0.0.0",
            "Status": "Active",
        },
        {
            "Id": "00000000-0000-0000-0000-000000000001",
            "Name": "UpToDate",
            "Version": "2.0.0.0",
            "Status": "Active",
        },
    ]


def _sample_packages() -> list[dict[str, Any]]:
    return [
        {
            "guid": "11111111222233334444555555555555",
            "name": "Intro Skipper",
            "overview": "https://example.org/intro-skipper",
            "versions": [
                {
                    "version": "0.1.10.0",
                    "changelog": "Fix credits detection",
                    "repositoryUrl": "https://example.org/repo.json",
                    "repositoryName": "Custom Repo",
                },
                {
                    "version": "0.1.8.0",
                    "changelog": "Older release",
                    "repositoryUrl": "https://example.org/repo.json",
                },
            ],
        },
        {
            "guid": "different-guid",
            "name": "StreamHub",
            "versions": [{"version": "1.2.3.0", "repositoryUrl": "https://example.org/sh.json"}],
        },
        {
            "guid": "99999999-8888-7777-6666-555555555555",
            "name": "Skip Me",
            "versions": [{"version": "9.0.0.0"}],
        },
        {
            "guid": "00000000-0000-0000-0000-000000000001",
            "name": "UpToDate",
            "versions": [{"version": "2.0.0.0"}],
        },
    ]


class _FakeResp:
    def __init__(self, status: int, data: Any = None) -> None:
        self.status = status
        self._data = data

    async def json(self, content_type: Any = None) -> Any:
        del content_type
        return self._data

    async def __aenter__(self) -> _FakeResp:
        return self

    async def __aexit__(self, *args: Any) -> bool:
        del args
        return False


class _FakeSession:
    def __init__(self, routes: dict[str, Any], calls: list[tuple[str, str]]) -> None:
        self._routes = routes
        self._calls = calls

    def get(self, url: str, headers: Any = None, timeout: Any = None) -> _FakeResp:
        del headers, timeout
        self._calls.append(("GET", url))
        if url in self._routes:
            return _FakeResp(200, self._routes[url])
        return _FakeResp(404)

    def post(self, url: str, headers: Any = None, timeout: Any = None) -> _FakeResp:
        del headers, timeout
        self._calls.append(("POST", url))
        return _FakeResp(204)


def test_parse_plugins_and_packages_matching_globs_and_ha_export_guard() -> None:
    srv = JellyfinServerConfig("main", "Living Room", "https://jf.example.org", "secret")
    provider = JellyfinUpdateProvider(
        lambda: None,  # type: ignore[arg-type,return-value]
        lambda: JellyfinUpdateProviderConfig(servers=[srv]),
    )
    items = provider.parse_plugins_and_packages(
        srv,
        _sample_plugins(),
        _sample_packages(),
        include_up_to_date=False,
        exclude_globs=["skip *"],
    )
    by_title = {i.title: i for i in items}
    assert set(by_title.keys()) == {"Intro Skipper", "StreamHub"}

    intro = by_title["Intro Skipper"]
    assert intro.category == CATEGORY_JELLYFIN
    assert intro.origin == "jellyfin"
    assert intro.is_home_assistant_origin() is False
    assert intro.has_update is True
    assert intro.phase == "AVAILABLE"
    assert intro.installed_version == "0.1.9.0"
    assert intro.latest_version == "0.1.10.0"
    assert intro.changelog_markdown == "Fix credits detection"
    assert intro.source_ref == "https://example.org/repo.json"
    assert intro.source_label == "Custom Repo"

    sh = by_title["StreamHub"]
    assert sh.phase == "RESTART_REQUIRED"
    assert sh.has_update is False

    all_items = provider.parse_plugins_and_packages(
        srv,
        _sample_plugins(),
        _sample_packages(),
        include_up_to_date=True,
        exclude_globs=[],
    )
    assert len(all_items) == 4


@pytest.mark.asyncio
async def test_multi_server_check_install_restart_and_server_update() -> None:
    base = "https://jf.example.org"
    calls: list[tuple[str, str]] = []
    routes = {
        f"{base}/Plugins": _sample_plugins()[:1],
        f"{base}/Packages": _sample_packages()[:1],
        f"{base}/System/Info": {"Version": "10.10.3", "ServerName": "Home JF"},
        f"{base}/gh/latest": {
            "tag_name": "v10.10.7",
            "html_url": "https://github.com/jellyfin/jellyfin/releases/tag/v10.10.7",
            "body": "Security fixes",
        },
    }
    session = _FakeSession(routes, calls)
    auto_restart = {"enabled": False}
    srv_dup = JellyfinServerConfig("dup", "Dup JF", base + "/", "tok")
    srv = JellyfinServerConfig("home", "Home JF", base, "tok")
    emitted: list[str] = []

    provider = JellyfinUpdateProvider(
        session_factory=lambda: session,  # type: ignore[arg-type,return-value]
        config_provider=lambda: JellyfinUpdateProviderConfig(
            servers=[srv, srv_dup],
            check_server_update=True,
            auto_restart_after_update=auto_restart["enabled"],
        ),
        on_item_update=lambda item: emitted.append(item.phase),
        github_release_url=f"{base}/gh/latest",
    )

    items = await provider.check_updates({})
    # Deduped to 1 server: 1 plugin + 1 server item
    assert len(items) == 2
    plugin_item = next(i for i in items if i.kind == "jellyfin_plugin")
    server_item = next(i for i in items if i.kind == "jellyfin_server")
    assert server_item.installed_version == "10.10.3"
    assert server_item.latest_version == "10.10.7"
    assert server_item.has_update is True
    assert server_item.supports_remote_trigger is False

    # Server update cannot be installed via plugin API
    srv_res = await provider.install_update(server_item)
    assert srv_res.ok is False

    # Skip / clear_skip
    assert (await provider.skip_update(plugin_item)).ok is True
    assert plugin_item.has_update is False
    assert (await provider.clear_skip(plugin_item)).ok is True
    assert plugin_item.has_update is True

    # Install without auto-restart
    calls.clear()
    res = await provider.install_update(plugin_item)
    assert res.ok is True
    assert res.data["restart_required"] is True
    assert res.data["restarted"] is False
    assert plugin_item.phase == "RESTART_REQUIRED"
    assert "RESTART_REQUIRED" in emitted
    assert any(c[0] == "POST" and "/Packages/Installed/Intro%20Skipper" in c[1] for c in calls)
    assert not any(c[0] == "POST" and c[1].endswith("/System/Restart") for c in calls)

    # Install with auto-restart enabled
    auto_restart["enabled"] = True
    res2 = await provider.install_update(plugin_item, version="0.1.10.0")
    assert res2.ok is True
    assert res2.data["restarted"] is True
    assert any(c[0] == "POST" and c[1].endswith("/System/Restart") for c in calls)

    # Explicit restart action
    calls.clear()
    r_res = await provider.execute_provider_action("restart_server", {"server_id": "home"})
    assert r_res.ok is True
    assert calls == [("POST", f"{base}/System/Restart")]

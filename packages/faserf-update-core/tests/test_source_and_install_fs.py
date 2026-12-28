"""Tests for source.py SHA256SUMS fallback + cache preservation and install_fs.py EXDEV/symlinks."""

from __future__ import annotations

import errno
import hashlib
import json
import os
import sys
from pathlib import Path

import pytest

PKG_SRC = Path(__file__).resolve().parents[1] / "src"
if str(PKG_SRC) not in sys.path:
    sys.path.insert(0, str(PKG_SRC))

from faserf_update_core import (  # noqa: E402
    HttpResponse,
    ReleaseAsset,
    ReleaseInfo,
    RepoCacheEntry,
    UpdateCacheStore,
    UpdateChecker,
    atomic_swap_dir,
    rollback_dir_swap,
)


class _DictTransport:
    def __init__(self, responses: dict[str, HttpResponse]) -> None:
        self._responses = responses
        self.calls: list[str] = []

    async def get(
        self, url: str, headers: dict[str, str], timeout_seconds: float
    ) -> HttpResponse:
        del headers, timeout_seconds
        self.calls.append(url)
        for needle, resp in self._responses.items():
            if needle in url:
                return resp
        return HttpResponse(status=404, headers={}, text="")


@pytest.mark.asyncio
async def test_source_fetches_sha256sums_when_asset_digest_missing(tmp_path: Path) -> None:
    expected_sha = hashlib.sha256(b"demo-zip-payload").hexdigest()
    api_body = json.dumps(
        [
            {
                "tag_name": "v2.0.0",
                "name": "v2.0.0",
                "prerelease": False,
                "draft": False,
                "assets": [
                    {
                        "name": "demo.zip",
                        "size": 16,
                        "digest": None,
                        "browser_download_url": "https://example.invalid/demo.zip",
                    },
                    {
                        "name": "SHA256SUMS.txt",
                        "size": 80,
                        "digest": None,
                        "browser_download_url": "https://example.invalid/SHA256SUMS.txt",
                    },
                ],
            }
        ]
    )
    transport = _DictTransport(
        {
            "api.github.com": HttpResponse(status=200, headers={}, text=api_body),
            "SHA256SUMS.txt": HttpResponse(
                status=200, headers={}, text=f"{expected_sha}  demo.zip\n"
            ),
        }
    )
    checker = UpdateChecker(
        transport,
        UpdateCacheStore(tmp_path / "cache.json"),
        jitter_ratio=0.0,
        clock=lambda: 1000.0,
    )
    res = await checker.check(
        "FaserF/ha-demo",
        installed_version="1.0.0",
        exact_asset="demo.zip",
    )
    assert res.status == "available"
    assert res.asset is not None and res.asset.name == "demo.zip"
    assert res.sha256 == expected_sha
    assert any("SHA256SUMS.txt" in u for u in transport.calls)


@pytest.mark.asyncio
async def test_fallback_never_overwrites_cached_releases_with_assets(
    tmp_path: Path,
) -> None:
    cache = UpdateCacheStore(tmp_path / "cache.json")
    cache.set(
        "FaserF/ha-demo",
        RepoCacheEntry(
            etag='"e1"',
            fetched_at=100.0,
            source="api",
            releases=[
                ReleaseInfo(
                    tag_name="v1.5.0",
                    assets=[
                        ReleaseAsset(
                            name="demo.zip",
                            size=10,
                            digest="sha256:" + "a" * 64,
                            browser_download_url="https://example.invalid/demo.zip",
                        )
                    ],
                )
            ],
        ),
    )
    atom_xml = (
        '<feed xmlns="http://www.w3.org/2005/Atom">'
        "<entry><id>tag:github.com,2008:Repository/1/v1.6.0</id>"
        "<title>v1.6.0</title><updated>2026-12-01T00:00:00Z</updated>"
        '<link href="https://github.com/FaserF/ha-demo/releases/tag/v1.6.0"/>'
        "<content>Notes</content></entry></feed>"
    )
    transport = _DictTransport(
        {
            "api.github.com": HttpResponse(status=500, headers={}, text=""),
            "releases.atom": HttpResponse(status=200, headers={}, text=atom_xml),
        }
    )
    checker = UpdateChecker(
        transport,
        cache,
        ttl_seconds=60.0,
        jitter_ratio=0.0,
        clock=lambda: 1000.0,
    )
    res = await checker.check(
        "FaserF/ha-demo",
        installed_version="1.0.0",
        exact_asset="demo.zip",
    )
    assert res.stale is True
    assert res.source == "cache"
    assert res.target is not None and res.target.tag_name == "v1.5.0"
    assert res.asset is not None and res.asset.name == "demo.zip"
    assert not any("releases.atom" in u for u in transport.calls)


def test_atomic_swap_handles_exdev_and_symlink_target(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    real_target = tmp_path / "real" / "comp"
    real_target.mkdir(parents=True)
    (real_target / "v.txt").write_text("old", encoding="utf-8")

    link_target = tmp_path / "link_comp"
    link_target.symlink_to(real_target)

    staged = tmp_path / "staged"
    staged.mkdir()
    (staged / "v.txt").write_text("new", encoding="utf-8")
    rollback = tmp_path / "rollback"

    orig_replace = os.replace
    triggered = False

    def _exdev_once(src: os.PathLike[str] | str, dst: os.PathLike[str] | str) -> None:
        nonlocal triggered
        if not triggered and Path(src) == staged:
            triggered = True
            raise OSError(errno.EXDEV, "Invalid cross-device link")
        orig_replace(src, dst)

    monkeypatch.setattr(os, "replace", _exdev_once)

    atomic_swap_dir(link_target, staged, rollback)
    assert triggered is True
    assert link_target.is_symlink()
    assert (link_target / "v.txt").read_text(encoding="utf-8") == "new"
    assert (rollback / "v.txt").read_text(encoding="utf-8") == "old"

    assert rollback_dir_swap(link_target, rollback) is True
    assert link_target.is_symlink()
    assert (link_target / "v.txt").read_text(encoding="utf-8") == "old"


@pytest.mark.asyncio
async def test_beta_channel_cold_atom_fallback_without_assets_reports_failed(
    tmp_path: Path,
) -> None:
    atom_xml = (
        '<feed xmlns="http://www.w3.org/2005/Atom">'
        "<entry><id>tag:github.com,2008:Repository/1/v0.10.0</id>"
        "<title>v0.10.0</title><updated>2026-12-28T06:00:00Z</updated>"
        '<link href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0"/>'
        "<content>Stable release</content></entry></feed>"
    )
    transport = _DictTransport(
        {
            "api.github.com": HttpResponse(status=403, headers={}, text="{}"),
            "releases.atom": HttpResponse(status=200, headers={}, text=atom_xml),
        }
    )
    checker = UpdateChecker(
        transport,
        UpdateCacheStore(tmp_path / "cache.json"),
        jitter_ratio=0.0,
        clock=lambda: 1000.0,
    )
    res = await checker.check(
        "FaserF/Cevlon",
        installed_version="0.9.0",
        channel="beta",
        require_asset=True,
        force=True,
    )
    assert res.status == "failed"
    assert res.reason == "fallback_missing_assets"
    assert res.target is not None and res.target.tag_name == "v0.10.0"


@pytest.mark.asyncio
async def test_beta_channel_atom_expanded_assets_recovers_v0100(tmp_path: Path) -> None:
    expected_sha = hashlib.sha256(b"apk").hexdigest()
    atom_xml = (
        '<feed xmlns="http://www.w3.org/2005/Atom">'
        "<entry><id>tag:github.com,2008:Repository/1/v0.10.0-dev1</id>"
        "<title>v0.10.0-dev1</title><updated>2026-12-28T05:00:00Z</updated>"
        '<link href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0-dev1"/></entry>'
        "<entry><id>tag:github.com,2008:Repository/1/v0.10.0</id>"
        "<title>v0.10.0</title><updated>2026-12-28T06:00:00Z</updated>"
        '<link href="https://github.com/FaserF/Cevlon/releases/tag/v0.10.0"/></entry></feed>'
    )
    expanded_html = (
        '<a href="/FaserF/Cevlon/releases/download/v0.10.0/Cevlon-0.10.0-arm64-fullfleet.apk">apk</a>'
        '<a href="/FaserF/Cevlon/releases/download/v0.10.0/SHA256SUMS.txt">sums</a>'
    )
    transport = _DictTransport(
        {
            "api.github.com": HttpResponse(status=429, headers={"retry-after": "60"}, text="{}"),
            "releases.atom": HttpResponse(status=200, headers={}, text=atom_xml),
            "expanded_assets/v0.10.0": HttpResponse(status=200, headers={}, text=expanded_html),
            "SHA256SUMS.txt": HttpResponse(
                status=200,
                headers={},
                text=f"{expected_sha}  Cevlon-0.10.0-arm64-fullfleet.apk\n",
            ),
        }
    )
    checker = UpdateChecker(
        transport,
        UpdateCacheStore(tmp_path / "cache.json"),
        jitter_ratio=0.0,
        clock=lambda: 1000.0,
    )
    res = await checker.check(
        "FaserF/Cevlon",
        installed_version="0.9.0",
        channel="beta",
        require_asset=True,
        asset_patterns=["*.apk"],
        force=True,
    )
    assert res.status == "available"
    assert res.source == "atom"
    assert res.target is not None and res.target.tag_name == "v0.10.0"
    assert res.asset is not None and res.asset.name == "Cevlon-0.10.0-arm64-fullfleet.apk"
    assert res.sha256 == expected_sha

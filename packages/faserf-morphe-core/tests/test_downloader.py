"""Tests for GitHub Releases and upstream APK downloader."""

from __future__ import annotations

import hashlib
from pathlib import Path
from typing import Any

import pytest

from faserf_morphe.engine.downloader import (
    DownloadError,
    MirrorBlockedError,
    download_file_atomic,
    download_github_release_asset,
    download_upstream_apk,
    fetch_github_release_metadata,
    is_cloudflare_blocked,
    select_release_asset,
)


class _FakeResponse:
    def __init__(
        self,
        status_code: int,
        *,
        payload: Any = None,
        content: bytes = b"",
        headers: dict[str, str] | None = None,
        raise_json: bool = False,
    ) -> None:
        self.status_code = status_code
        self._payload = payload
        self.content = content
        self.text = content.decode("utf-8", errors="ignore")
        self.headers = headers or {}
        self._raise_json = raise_json

    def json(self) -> Any:
        if self._raise_json:
            raise ValueError("invalid json")
        return self._payload

    def iter_content(self, chunk_size: int = 1024) -> Any:
        for idx in range(0, len(self.content), chunk_size):
            yield self.content[idx : idx + chunk_size]


class _FakeSession:
    def __init__(self, responses: list[Any]) -> None:
        self._responses = list(responses)
        self.calls: list[tuple[str, dict[str, Any]]] = []

    def get(self, url: str, **kwargs: Any) -> Any:
        self.calls.append((url, kwargs))
        item = self._responses.pop(0)
        if isinstance(item, Exception):
            raise item
        return item


def test_github_release_asset_download_verifies_digest(tmp_path: Path) -> None:
    jar_bytes = b"PK\x03\x04fake-morphe-cli-binary"
    jar_sha = hashlib.sha256(jar_bytes).hexdigest()
    release_payload = {
        "tag_name": "v2.4.0",
        "assets": [
            {
                "name": "patches-v2.4.0.mpp",
                "browser_download_url": "https://example.invalid/patches-v2.4.0.mpp",
            },
            {
                "name": "morphe-cli-2.4.0-all.jar",
                "browser_download_url": "https://example.invalid/morphe-cli-2.4.0-all.jar",
                "digest": f"sha256:{jar_sha}",
            },
        ],
    }
    session = _FakeSession(
        [
            _FakeResponse(200, payload=release_payload),
            _FakeResponse(
                200,
                content=jar_bytes,
                headers={"content-type": "application/java-archive"},
            ),
        ]
    )

    asset = download_github_release_asset(
        "MorpheApp/morphe-cli",
        "morphe-cli-*.jar",
        tmp_path,
        token="ghp_test",
        http_session=session,
    )
    assert asset.name == "morphe-cli-2.4.0-all.jar"
    assert asset.version == "v2.4.0"
    assert asset.sha256 == jar_sha
    assert asset.size == len(jar_bytes)
    assert asset.repo == "MorpheApp/morphe-cli"
    assert asset.path.read_bytes() == jar_bytes
    assert session.calls[0][0] == "https://api.github.com/repos/MorpheApp/morphe-cli/releases/latest"
    assert session.calls[0][1]["headers"]["Authorization"] == "Bearer ghp_test"


def test_github_release_tagged_and_selector_errors() -> None:
    session = _FakeSession(
        [_FakeResponse(200, payload={"tag_name": "v1.0.0", "assets": [{"name": "a.txt", "browser_download_url": "https://x/a"}]})]
    )
    meta = fetch_github_release_metadata("owner/repo", tag="v1.0.0", http_session=session)
    assert session.calls[0][0].endswith("/releases/tags/v1.0.0")

    with pytest.raises(DownloadError, match="No release asset matching"):
        select_release_asset(meta, "*.mpp")

    with pytest.raises(DownloadError, match="Invalid GitHub repository slug"):
        fetch_github_release_metadata("not-a-slug", http_session=session)


def test_download_sha256_mismatch_removes_temp_file(tmp_path: Path) -> None:
    dest = tmp_path / "bundle.mpp"
    session = _FakeSession([_FakeResponse(200, content=b"actual-bytes")])

    with pytest.raises(DownloadError, match="SHA-256 mismatch"):
        download_file_atomic(
            "https://example.invalid/bundle.mpp",
            dest,
            expected_sha256="0" * 64,
            http_session=session,
        )
    assert not dest.exists()
    assert list(tmp_path.iterdir()) == []


def test_download_empty_and_invalid_url_fail_cleanly(tmp_path: Path) -> None:
    dest = tmp_path / "empty.apk"
    session = _FakeSession([_FakeResponse(200, content=b"")])

    with pytest.raises(DownloadError, match="empty"):
        download_file_atomic("https://example.invalid/empty.apk", dest, http_session=session)
    assert not dest.exists()

    with pytest.raises(DownloadError, match="Unsupported or invalid download URL"):
        download_file_atomic("file:///etc/passwd", dest, http_session=session)


def test_cloudflare_and_html_mirror_blocks_raise_cleanly(tmp_path: Path) -> None:
    assert is_cloudflare_blocked(403, {"server": "cloudflare"}, "")
    assert is_cloudflare_blocked(200, {"cf-mitigated": "challenge"}, "")
    assert is_cloudflare_blocked(200, {}, "<title>Just a moment...</title>")
    assert not is_cloudflare_blocked(404, {"server": "nginx"}, "Not Found")

    dest = tmp_path / "app.apk"
    cf_403 = _FakeSession(
        [_FakeResponse(403, content=b"blocked", headers={"server": "cloudflare", "cf-ray": "abc-DEF"})]
    )
    with pytest.raises(MirrorBlockedError, match="Cloudflare"):
        download_upstream_apk("https://mirror.example.invalid/app.apk", dest, http_session=cf_403)

    cf_html_200 = _FakeSession(
        [
            _FakeResponse(
                200,
                content=b"<html><script src='/__cf_chl_jschl'></script></html>",
                headers={"content-type": "text/html; charset=utf-8"},
            )
        ]
    )
    with pytest.raises(MirrorBlockedError, match="Cloudflare HTML challenge"):
        download_upstream_apk("https://mirror.example.invalid/app.apk", dest, http_session=cf_html_200)

    plain_html_200 = _FakeSession(
        [_FakeResponse(200, content=b"<html>error</html>", headers={"content-type": "text/html"})]
    )
    with pytest.raises(DownloadError, match="HTML page instead of binary"):
        download_upstream_apk("https://mirror.example.invalid/app.apk", dest, http_session=plain_html_200)


def test_upstream_apk_mirror_hook_resolution(tmp_path: Path) -> None:
    apk_bytes = b"PK\x03\x04upstream-apk"
    apk_sha = hashlib.sha256(apk_bytes).hexdigest()
    session = _FakeSession([_FakeResponse(200, content=apk_bytes)])
    dest = tmp_path / "youtube-arm64-v8a.apk"

    def hook(identifier: str) -> str:
        assert identifier == "youtube"
        return "https://cdn.example.invalid/direct/youtube.apk"

    asset = download_upstream_apk(
        "youtube",
        dest,
        version="20.10.0",
        expected_sha256=apk_sha,
        mirror_hook=hook,
        http_session=session,
    )
    assert asset.url == "https://cdn.example.invalid/direct/youtube.apk"
    assert asset.version == "20.10.0"
    assert asset.sha256 == apk_sha
    assert dest.read_bytes() == apk_bytes

    with pytest.raises(DownloadError, match="mirror hook returned empty"):
        download_upstream_apk("youtube", dest, mirror_hook=lambda _x: "", http_session=session)

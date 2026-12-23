"""Unit tests for sync scripts/github_api.py helper."""

from __future__ import annotations

import io
import json
import sys
import urllib.error
from pathlib import Path
from unittest.mock import patch

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from scripts.github_api import (  # noqa: E402
    DiskGitHubCache,
    GitHubScriptRateLimitError,
    github_request,
)


class _FakeHTTPResp:
    def __init__(self, body: str, headers: dict[str, str] | None = None) -> None:
        self._body = body.encode("utf-8")
        self.headers = headers or {}

    def __enter__(self) -> _FakeHTTPResp:
        return self

    def __exit__(self, *_args: object) -> None:
        return None

    def read(self) -> bytes:
        return self._body


def test_disk_cache_immutable_and_etag_304(tmp_path: Path) -> None:
    sha = "cf6f7904242a3ee2a85380191d31d094bbdf0ebe"
    cache = DiskGitHubCache(tmp_path / "api.json")
    calls = 0

    def fake_urlopen(req, timeout=30):
        nonlocal calls
        calls += 1
        if calls == 1:
            return _FakeHTTPResp(json.dumps({"sha": sha}), {"ETag": '"v1"'})
        raise AssertionError("Immutable commit must hit cache!")

    with patch("urllib.request.urlopen", side_effect=fake_urlopen):
        assert github_request(f"/repos/o/r/git/commits/{sha}", cache=cache) == {
            "sha": sha
        }
        assert github_request(f"/repos/o/r/git/commits/{sha}", cache=cache) == {
            "sha": sha
        }
    assert calls == 1

    # Mutable path sends If-None-Match and handles 304
    calls2 = 0

    def fake_urlopen_etag(req, timeout=30):
        nonlocal calls2
        calls2 += 1
        if calls2 == 1:
            return _FakeHTTPResp(json.dumps({"v": 1}), {"ETag": '"m1"'})
        assert req.get_header("If-none-match") == '"m1"'
        raise urllib.error.HTTPError(
            req.full_url, 304, "Not Modified", {"ETag": '"m1"'}, io.BytesIO(b"")
        )

    with patch("urllib.request.urlopen", side_effect=fake_urlopen_etag):
        assert github_request("/repos/o/r/commits/main", cache=cache) == {"v": 1}
        assert github_request("/repos/o/r/commits/main", cache=cache) == {"v": 1}
    assert calls2 == 2


def test_rate_limit_raises_typed_error(tmp_path: Path) -> None:
    cache = DiskGitHubCache(tmp_path / "rl.json")

    def fake_urlopen(req, timeout=30):
        raise urllib.error.HTTPError(
            req.full_url,
            403,
            "Forbidden",
            {"X-RateLimit-Remaining": "0", "X-RateLimit-Reset": "1999999999"},
            io.BytesIO(b'{"message":"API rate limit exceeded"}'),
        )

    with patch("urllib.request.urlopen", side_effect=fake_urlopen):
        with pytest.raises(GitHubScriptRateLimitError):
            github_request("/repos/o/r", cache=cache, stale_on_rate_limit=False)

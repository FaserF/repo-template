"""Unit tests for centralized async GitHub client base."""

from __future__ import annotations

import asyncio
import sys
from datetime import UTC, datetime, timedelta
from email.utils import format_datetime
from pathlib import Path
from typing import Any

import pytest

sys.path.insert(
    0,
    str(
        Path(__file__).resolve().parents[1] / "packages" / "faserf-ha-templates" / "src"
    ),
)

from faserf_ha_templates.github_client_base import (  # noqa: E402
    GitHubAPIError,
    GitHubHttpClient,
    GitHubRateLimitError,
    GitHubReauthRequiredError,
    GitHubResponseCache,
    GitHubTokenCache,
    RateLimitTracker,
    hash_token,
    is_immutable_git_path,
    is_rate_limit_response,
    parse_retry_after,
    redact_token,
)


class _FakeResp:
    def __init__(
        self,
        status: int,
        data: Any = None,
        headers: dict[str, str] | None = None,
        text_body: str | None = None,
    ) -> None:
        self.status = status
        self._data = data
        self.headers = headers or {}
        self._text = (
            text_body if text_body is not None else ("" if data is None else str(data))
        )

    async def __aenter__(self) -> _FakeResp:
        return self

    async def __aexit__(self, *_args: object) -> None:
        return None

    async def json(self, content_type: str | None = None) -> Any:
        _ = content_type
        if isinstance(self._data, Exception):
            raise self._data
        return self._data

    async def text(self, encoding: str = "utf-8", errors: str = "replace") -> str:
        _ = (encoding, errors)
        return self._text


class _FakeSession:
    def __init__(self, responses: list[_FakeResp]) -> None:
        self._responses = list(responses)
        self.calls: list[tuple[str, str, dict[str, str]]] = []

    def request(
        self,
        method: str,
        url: str,
        *,
        headers: dict[str, str] | None = None,
        params: dict[str, Any] | None = None,
        json: dict[str, Any] | None = None,
        timeout: Any = None,
    ) -> _FakeResp:
        _ = (params, json, timeout)
        self.calls.append((method, url, dict(headers or {})))
        return self._responses.pop(0)


def test_helpers_immutable_and_redaction() -> None:
    sha = "cf6f7904242a3ee2a85380191d31d094bbdf0ebe"
    assert is_immutable_git_path(f"/repos/FaserF/homeassistant/git/commits/{sha}")
    assert is_immutable_git_path(
        f"/repos/FaserF/homeassistant/git/trees/{sha}?recursive=1"
    )
    assert is_immutable_git_path(f"/repos/FaserF/homeassistant/git/blobs/{sha}")
    assert not is_immutable_git_path("/repos/FaserF/homeassistant/commits/main")
    assert (
        redact_token("bad ghp_secret123 here", "ghp_secret123") == "bad <REDACTED> here"
    )
    assert hash_token("abc") == hash_token("abc")
    assert hash_token("abc") != "abc"
    assert hash_token(None) == "anon"


def test_parse_retry_after_int_and_http_date() -> None:
    now = datetime(2026, 12, 24, 0, 0, 0, tzinfo=UTC)
    assert parse_retry_after("120", now=now) == 120
    future_hdr = format_datetime(now + timedelta(seconds=90), usegmt=True)
    assert parse_retry_after(future_hdr, now=now) == 90
    assert parse_retry_after("invalid", now=now) is None


def test_is_rate_limit_detection() -> None:
    assert is_rate_limit_response(429, {}, "", "core", 10) == (True, True)
    assert is_rate_limit_response(403, {"Retry-After": "60"}, "", "core", 10) == (
        True,
        True,
    )
    assert is_rate_limit_response(403, {}, "", "core", 0) == (True, False)
    assert is_rate_limit_response(
        403, {}, "API rate limit exceeded for user ID 12374134", "core", None
    ) == (True, False)
    assert is_rate_limit_response(403, {}, "secondary rate limit", "core", None) == (
        True,
        True,
    )
    assert is_rate_limit_response(403, {}, "Resource not accessible", "core", 4000) == (
        False,
        False,
    )


@pytest.mark.asyncio
async def test_immutable_git_object_cache_and_disk_persistence(tmp_path: Path) -> None:
    sha = "cf6f7904242a3ee2a85380191d31d094bbdf0ebe"
    disk = tmp_path / "gh_cache.json"
    cache = GitHubResponseCache(disk_path=disk)
    session = _FakeSession([_FakeResp(200, {"sha": sha, "tree": {"sha": "t1"}})])
    client = GitHubHttpClient(session, cache=cache)
    first = await client.request_json(
        "GET", f"/repos/o/r/git/commits/{sha}", token="tok"
    )
    second = await client.request_json(
        "GET", f"/repos/o/r/git/commits/{sha}", token="tok"
    )
    assert first == second
    assert len(session.calls) == 1

    # Reload from disk and verify zero extra network calls
    reloaded = GitHubHttpClient(
        _FakeSession([]), cache=GitHubResponseCache(disk_path=disk)
    )
    third = await reloaded.request_json(
        "GET", f"/repos/o/r/git/commits/{sha}", token="tok"
    )
    assert third == {"sha": sha, "tree": {"sha": "t1"}}


@pytest.mark.asyncio
async def test_etag_304_and_stale_on_rate_limit() -> None:
    session = _FakeSession(
        [
            _FakeResp(
                200,
                {"sha": "abc"},
                headers={"ETag": '"v1"', "X-RateLimit-Remaining": "100"},
            ),
            _FakeResp(304, headers={"ETag": '"v1"', "X-RateLimit-Remaining": "100"}),
            _FakeResp(
                403,
                headers={
                    "X-RateLimit-Remaining": "0",
                    "X-RateLimit-Reset": "1999999999",
                },
                text_body="API rate limit exceeded",
            ),
        ]
    )
    client = GitHubHttpClient(session)
    d1 = await client.request_json("GET", "/repos/o/r/commits/main", token="t1")
    d2 = await client.request_json("GET", "/repos/o/r/commits/main", token="t1")
    assert session.calls[1][2]["If-None-Match"] == '"v1"'
    assert d1 == d2 == {"sha": "abc"}
    # Rate-limited returns stale cached payload instead of crashing
    d3 = await client.request_json("GET", "/repos/o/r/commits/main", token="t1")
    assert d3 == {"sha": "abc"}


@pytest.mark.asyncio
async def test_rate_limit_error_and_proactive_cooldown() -> None:
    session = _FakeSession(
        [
            _FakeResp(
                403,
                headers={
                    "X-RateLimit-Remaining": "0",
                    "X-RateLimit-Reset": "1999999999",
                },
                text_body="API rate limit exceeded",
            )
        ]
    )
    client = GitHubHttpClient(session)
    with pytest.raises(GitHubRateLimitError):
        await client.request_json("GET", "/repos/o/r/git/commits/main", token="t1")
    # Second call short-circuits proactively without hitting network
    with pytest.raises(GitHubRateLimitError):
        await client.request_json("GET", "/repos/o/r/git/commits/main", token="t1")
    assert len(session.calls) == 1


@pytest.mark.asyncio
async def test_token_cache_and_401_invalidation() -> None:
    tcache = GitHubTokenCache()
    session = _FakeSession(
        [
            _FakeResp(
                200, {"login": "FaserF"}, headers={"X-OAuth-Scopes": "repo, read:org"}
            ),
            _FakeResp(401, text_body="Bad credentials"),
        ]
    )
    client = GitHubHttpClient(session, token_cache=tcache)
    info1 = await client.validate_token_cached("tok-xyz")
    info2 = await client.validate_token_cached("tok-xyz")
    assert info1 == info2 == {"login": "FaserF", "scopes": ["repo", "read:org"]}
    assert len(session.calls) == 1
    with pytest.raises(GitHubReauthRequiredError):
        await client.request_json("GET", "/repos/o/r", token="tok-xyz")
    assert tcache.get("tok-xyz") is None


@pytest.mark.asyncio
async def test_single_flight_coalescing_and_5xx_retry() -> None:
    session = _FakeSession(
        [
            _FakeResp(502, text_body="Bad Gateway"),
            _FakeResp(200, {"ok": True}, headers={"ETag": '"e1"'}),
        ]
    )
    client = GitHubHttpClient(session, max_retries=2)
    r1, r2 = await asyncio.gather(
        client.request_json("GET", "/repos/o/r", token="tok"),
        client.request_json("GET", "/repos/o/r", token="tok"),
    )
    assert r1 == r2 == {"ok": True}
    assert len(session.calls) == 2


def test_tracker_circuit_breaker() -> None:
    tr = RateLimitTracker()
    assert not tr.is_circuit_open
    tr.record_failure()
    tr.record_failure()
    assert not tr.is_circuit_open
    tr.record_failure()
    assert tr.is_circuit_open
    tr.record_success()
    assert not tr.is_circuit_open


@pytest.mark.asyncio
async def test_non_rate_limit_403_raises_api_error() -> None:
    session = _FakeSession([_FakeResp(403, text_body="Must have admin rights")])
    client = GitHubHttpClient(session)
    with pytest.raises(GitHubAPIError) as exc:
        await client.request_json("GET", "/repos/o/r", token="tok")
    assert exc.value.status == 403

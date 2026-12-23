"""Tests for centralized GitHub API helpers across Python & Bash layers."""

from __future__ import annotations

import json
import os
import stat
import subprocess
import sys
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import AsyncMock, MagicMock

import pytest

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "packages" / "faserf-update-core" / "src"))
sys.path.insert(0, str(ROOT / "packages" / "faserf-ha-templates" / "src"))
sys.path.insert(0, str(ROOT / "packages" / "faserf-addon-sdk" / "src"))

from faserf_addon_sdk.github_api import (  # noqa: E402
    async_addon_github_get,
    reset_sentinel_backoff,
    resolve_addon_github_token,
)
from faserf_ha_templates.config_flow_base import BaseOptionsFlow  # noqa: E402
from faserf_ha_templates.github_api_base import (  # noqa: E402
    CONF_GITHUB_TOKEN,
    SENTINEL_GITHUB_PROVIDER_KEY,
    get_entry_github_token,
    get_github_auth_status,
)
from faserf_update_core.github_api import (  # noqa: E402
    GitHubApiClient,
    GitHubResponse,
    normalize_github_api_path,
)
from faserf_update_core.transport import HttpResponse  # noqa: E402


class _FakeTransport:
    def __init__(self, resp: HttpResponse | None = None) -> None:
        self.calls: list[tuple[str, dict[str, str]]] = []
        self.resp = resp or HttpResponse(200, {"etag": '"e1"'}, "[]")

    async def get(
        self, url: str, headers: dict[str, str], timeout: float
    ) -> HttpResponse | None:
        del timeout
        self.calls.append((url, dict(headers)))
        return self.resp


@pytest.mark.asyncio
async def test_update_core_precedence_local_token_over_sentinel() -> None:
    transport = _FakeTransport()
    sentinel = AsyncMock(
        return_value=GitHubResponse(200, "[]", {}, auth_source="ha_sentinel")
    )
    client = GitHubApiClient(
        transport,
        github_token="ghp_local_123",
        sentinel_proxy=sentinel,
    )
    resp = await client.get("https://api.github.com/repos/FaserF/demo/releases")
    assert resp is not None
    assert resp.auth_source == "local_token"
    sentinel.assert_not_awaited()
    assert transport.calls[0][1]["Authorization"] == "Bearer ghp_local_123"


@pytest.mark.asyncio
async def test_update_core_uses_sentinel_when_no_local_token() -> None:
    transport = _FakeTransport()
    sentinel = AsyncMock(
        return_value=GitHubResponse(
            200,
            '[{"tag_name":"v1.0.0"}]',
            {"x-sentinel-auth": "ha_sentinel", "etag": '"s1"'},
            auth_source="ha_sentinel",
        )
    )
    client = GitHubApiClient(transport, sentinel_proxy=sentinel)
    resp = await client.get("/repos/FaserF/demo/releases", etag='"old"')
    assert resp is not None
    assert resp.auth_source == "ha_sentinel"
    sentinel.assert_awaited_once()
    assert transport.calls == []


@pytest.mark.asyncio
async def test_update_core_falls_back_to_anonymous_when_sentinel_unavailable() -> None:
    transport = _FakeTransport()
    sentinel = AsyncMock(
        return_value=GitHubResponse(
            503, "", {"x-sentinel-auth": "none"}, auth_source="none"
        )
    )
    client = GitHubApiClient(transport, sentinel_proxy=sentinel)
    resp = await client.get("/repos/FaserF/demo/releases")
    assert resp is not None
    assert resp.auth_source == "anonymous"
    assert len(transport.calls) == 1
    assert "Authorization" not in transport.calls[0][1]


def test_normalize_github_api_path() -> None:
    assert (
        normalize_github_api_path("https://api.github.com/repos/a/b/releases?x=1")
        == "/repos/a/b/releases?x=1"
    )
    assert normalize_github_api_path("repos/a/b/tags") == "/repos/a/b/tags"


def test_ha_templates_token_and_auth_status() -> None:
    entry = SimpleNamespace(options={CONF_GITHUB_TOKEN: "  ghp_opt  "}, data={})
    assert get_entry_github_token(entry) == "ghp_opt"
    provider = SimpleNamespace(
        is_sharing_enabled=lambda: True,
        is_authenticated=lambda: True,
    )
    hass = SimpleNamespace(data={SENTINEL_GITHUB_PROVIDER_KEY: provider})
    assert get_github_auth_status(hass, entry)["source"] == "local_token"
    empty_entry = SimpleNamespace(options={}, data={})
    assert get_github_auth_status(hass, empty_entry)["source"] == "ha_sentinel"
    assert get_github_auth_status(SimpleNamespace(data={}), empty_entry)["source"] == (
        "anonymous"
    )


def test_base_options_flow_auto_injects_github_api_section() -> None:
    entry = SimpleNamespace(options={}, data={})
    flow = BaseOptionsFlow(entry)
    schema = flow.build_section_schema({"general": ({}, False)})
    keys = [getattr(k, "schema", k) for k in schema.schema]
    assert "github_api" in keys
    assert "HA Sentinel" in flow.get_github_auth_hint("en")


def test_addon_resolve_github_token(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    monkeypatch.delenv("GITHUB_TOKEN", raising=False)
    opts = tmp_path / "options.json"
    opts.write_text(json.dumps({"github_token": "tok_from_opts"}), encoding="utf-8")
    assert resolve_addon_github_token(options_path=opts) == "tok_from_opts"
    assert (
        resolve_addon_github_token("tok_explicit", options_path=opts) == "tok_explicit"
    )


@pytest.mark.asyncio
async def test_addon_github_get_sentinel_fallback(
    tmp_path: Path, monkeypatch: pytest.MonkeyPatch
) -> None:
    reset_sentinel_backoff()
    monkeypatch.delenv("GITHUB_TOKEN", raising=False)
    monkeypatch.setenv("SUPERVISOR_TOKEN", "sup_123")
    opts = tmp_path / "options.json"
    opts.write_text("{}", encoding="utf-8")

    class _FakeResp:
        def __init__(self, status: int, body: bytes, headers: dict[str, str]) -> None:
            self.status = status
            self._body = body
            self.headers = headers

        async def read(self) -> bytes:
            return self._body

        async def __aenter__(self) -> _FakeResp:
            return self

        async def __aexit__(self, *args: object) -> bool:
            return False

    session = MagicMock()
    session.get = MagicMock(
        return_value=_FakeResp(
            200, b'[{"tag_name":"v1.0.0"}]', {"X-Sentinel-Auth": "ha_sentinel"}
        )
    )
    status, body, _hdrs, source = await async_addon_github_get(
        session, "/repos/FaserF/demo/releases", options_path=opts
    )
    assert status == 200
    assert source == "ha_sentinel"
    assert b"v1.0.0" in body
    assert "supervisor/core/api/ha_sentinel/github_proxy" in session.get.call_args[0][0]


def test_bash_github_api_precedence(tmp_path: Path) -> None:
    script = ROOT / "shared" / "update" / "bash" / "faserf_github_api.sh"
    bin_dir = tmp_path / "bin"
    bin_dir.mkdir()
    log_file = tmp_path / "curl.log"
    fake_curl = bin_dir / "curl"
    fake_curl.write_text(
        f"""#!/usr/bin/env bash
echo "$@" >> "{log_file}"
out=""
hdr=""
while [ $# -gt 0 ]; do
  case "$1" in
    -o) out="$2"; shift 2 ;;
    -D) hdr="$2"; shift 2 ;;
    *) shift ;;
  esac
done
printf '[]' > "$out"
printf 'HTTP/1.1 200 OK\\r\\nX-Sentinel-Auth: ha_sentinel\\r\\nETag: "b1"\\r\\n\\r\\n' > "$hdr"
printf '200'
""",
        encoding="utf-8",
    )
    fake_curl.chmod(fake_curl.stat().st_mode | stat.S_IEXEC)

    env = dict(os.environ)
    env["PATH"] = f"{bin_dir}:{env['PATH']}"
    env.pop("GITHUB_TOKEN", None)
    env["SUPERVISOR_TOKEN"] = "sup_test"
    out_file = tmp_path / "out.json"
    etag_file = tmp_path / "etag"

    res = subprocess.run(
        [
            "bash",
            "-c",
            f'source "{script}" && faserf_github_api_get "/repos/FaserF/demo/releases?per_page=1" "{out_file}" "{etag_file}"',
        ],
        env=env,
        capture_output=True,
        text=True,
        check=True,
    )
    assert res.stdout.strip() == "200"
    assert "supervisor/core/api/ha_sentinel/github_proxy" in log_file.read_text()
    assert etag_file.read_text().strip() == '"b1"'

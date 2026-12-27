# SPDX-License-Identifier: MIT
"""Unit tests for system_updates and github_release_sync."""

from __future__ import annotations

import email.message
import io
import json
import urllib.error
from types import SimpleNamespace

import pytest
from faserf_update_core.github_release_sync import fetch_latest_tag_sync
from faserf_update_core.system_updates import (
    SourceSpec,
    compute_system_fingerprint,
    compute_system_metadata,
    count_by_source,
    format_system_version_labels,
    is_major_bump,
    is_version_newer,
    register_source,
    render_system_changelog_markdown,
    resolve_source_key,
    shorten_os_name,
    split_actionable_and_advisory,
)


def test_shorten_os_name() -> None:
    assert shorten_os_name("Debian GNU/Linux 13 (trixie)") == "Debian 13"
    assert shorten_os_name("Ubuntu 26.04.1 LTS") == "Ubuntu 26.04"
    assert shorten_os_name("") == "System"


def test_version_helpers_and_major_bump() -> None:
    assert is_version_newer("3.12.0", "3.15.0") is True
    assert is_version_newer("3.15.0", "3.15.0") is False
    assert is_major_bump("2.2", "3.2") is True
    assert is_major_bump("5.7.0", "5.12.1") is False


def test_split_and_labels() -> None:
    items = [
        {"source": "linux.lang.pip", "name": "acme", "current": "5.7.0", "latest": "5.12.1"},
        {"source": "linux.lang.npm", "name": "npm", "current": "11.21.3", "latest": "12.2.3"},
        {"source": "tool", "name": "yq", "current": "4.45.4", "latest": "4.55.1"},
    ]
    act, adv = split_actionable_and_advisory(items)
    assert len(act) == 2
    assert len(adv) == 1
    assert adv[0]["source"] == "linux.lang.pip"
    assert adv[0]["advisory"] is True
    assert count_by_source(act) == {"linux.tool.cli": 1, "linux.lang.npm": 1}

    meta = compute_system_metadata(act, adv)
    assert meta == {"reboot_required": False, "confirm_required": True, "major_count": 1}

    inst0, lat0 = format_system_version_labels("Debian GNU/Linux 13 (trixie)", [])
    assert inst0 == "Debian 13 (current)"
    assert lat0 == "Debian 13 (current)"

    fp = compute_system_fingerprint(act)
    inst, lat = format_system_version_labels("Debian GNU/Linux 13 (trixie)", act, fingerprint=fp)
    assert inst == "2 outdated"
    assert lat == f"CLI 1 · npm 1 · #{fp}"


def test_windows_custom_and_invalid_source_keys() -> None:
    assert resolve_source_key("wu") == "windows.os.update"
    assert resolve_source_key("winget") == "windows.pkg.winget"
    assert resolve_source_key("apt-get") == "linux.pkg.apt"
    with pytest.raises(ValueError):
        resolve_source_key("unknown_flat")

    custom = register_source(
        SourceSpec(
            key="custom.pkg.nix",
            os_family="custom",
            kind="pkg",
            tool="nix",
            short_label="Nix",
            title="Nix Store Packages",
            sort_order=90,
        )
    )
    assert custom.key == "custom.pkg.nix"
    items = [
        {"source": "windows.os.update", "name": "KB5049999", "current": "26100.1", "latest": "26100.2"},
        {"source": "windows.pkg.winget", "name": "Git.Git", "current": "2.48.0", "latest": "3.0.0"},
        {"source": "custom.pkg.nix", "name": "ripgrep", "current": "14.0", "latest": "14.1"},
    ]
    act, adv = split_actionable_and_advisory(items)
    assert not adv
    meta = compute_system_metadata(act, adv)
    assert meta == {"reboot_required": True, "confirm_required": True, "major_count": 1}
    md = render_system_changelog_markdown(act, os_name="Windows 11 Pro")
    assert "WinUp 1 · Winget 1 · Nix 1" in md
    assert "↻ reboot" in md
    assert "confirm" in md


def test_render_changelog_collapsible_and_capped() -> None:
    items = [
        {"source": "linux.lang.pip", "name": f"pkg{i:02d}", "current": "1.0.0", "latest": "1.1.0"}
        for i in range(25)
    ] + [
        {"source": "linux.lang.pip", "name": "zmajor", "current": "1.0.0", "latest": "2.0.0"},
        {"source": "linux.tool.cli", "name": "yq", "current": "4.45.4", "latest": "4.55.1"},
    ]
    md = render_system_changelog_markdown(
        items, warnings=["note-a"], os_name="Debian GNU/Linux 13 (trixie)"
    )
    assert "**1 actionable** (CLI 1) · 26 advisory · ⚠ 1 major" in md
    assert "<details><summary>Standalone CLI Tools (1)</summary>" in md
    assert "Python Dev Venv (Advisory) (26 advisory — not auto-installed, ⚠ 1 major)" in md
    assert "| `zmajor` | `1.0.0` | `2.0.0` | ⚠ major |" in md
    assert "… and 6 more" in md
    assert "<details><summary>Notes (1)</summary>" in md


class _FakeResp:
    def __init__(self, body: str, headers: dict[str, str] | None = None) -> None:
        self._body = body.encode("utf-8")
        self.headers = headers or {}

    def read(self) -> bytes:
        return self._body

    def __enter__(self) -> _FakeResp:
        return self

    def __exit__(self, *args: object) -> bool:
        return False


def test_fetch_latest_tag_sync_403_falls_back_to_gh_then_atom() -> None:
    def fake_403(req: object, timeout: float = 15.0) -> object:
        hdrs = email.message.Message()
        hdrs["X-RateLimit-Reset"] = "2000"
        raise urllib.error.HTTPError("https://api.github.com", 403, "Forbidden", hdrs, io.BytesIO(b""))

    res_gh = fetch_latest_tag_sync(
        "mikefarah/yq",
        now_fn=lambda: 1000.0,
        urlopen_fn=fake_403,
        which_fn=lambda name: "/usr/bin/gh",
        run_fn=lambda *a, **kw: SimpleNamespace(
            returncode=0, stdout=json.dumps({"tagName": "v4.55.1"}), stderr=""
        ),
    )
    assert res_gh.tag == "4.55.1"
    assert res_gh.source == "gh"
    assert res_gh.rate_limit_until == 2000.0
    assert res_gh.warning is None

    atom_xml = """<?xml version="1.0" encoding="UTF-8"?>
    <feed xmlns="http://www.w3.org/2005/Atom">
      <entry>
        <id>tag:github.com,2008:Repository/1/v4.56.0</id>
        <updated>2026-12-27T00:00:00Z</updated>
        <link rel="alternate" href="https://github.com/mikefarah/yq/releases/tag/v4.56.0"/>
        <title>v4.56.0</title>
      </entry>
    </feed>"""

    calls: list[str] = []

    def fake_atom_only(req: object, timeout: float = 15.0) -> object:
        url = getattr(req, "full_url", "")
        calls.append(url)
        return _FakeResp(atom_xml)

    res_atom = fetch_latest_tag_sync(
        "mikefarah/yq",
        rate_limit_until=2000.0,
        now_fn=lambda: 1500.0,
        urlopen_fn=fake_atom_only,
        which_fn=lambda name: None,
    )
    assert res_atom.tag == "4.56.0"
    assert res_atom.source == "atom"
    assert calls == ["https://github.com/mikefarah/yq/releases.atom"]

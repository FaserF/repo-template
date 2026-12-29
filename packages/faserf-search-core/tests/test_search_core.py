# SPDX-License-Identifier: MIT
from __future__ import annotations

import sys
from pathlib import Path

_SRC = str(Path(__file__).resolve().parents[1] / "src")
if _SRC not in sys.path:
    sys.path.insert(0, _SRC)

from faserf_search_core import (  # noqa: E402
    SearchPluginExtension,
    SearchPluginRegistry,
    clear_user_recents,
    load_fallback,
    record_fallback,
)


def test_fallback_select_shortcut_skip_and_daytype(tmp_path: Path) -> None:
    fb = tmp_path / "search_fb.json"
    record_fallback(
        fb, "alice", "app:yt", "apps", "YouTube", "Video", "yt", 20, "home", None, None,
        event_type="select", day_type="WEEKEND",
    )
    record_fallback(
        fb, "alice", "app:yt", "apps", "YouTube", "Video", "yt", 20, "home", None, None,
        event_type="select", day_type="WEEKEND",
    )
    record_fallback(
        fb, "alice", "app:ym", "apps", "YT Music", "Audio", "yt", 20, "home", None, None,
        event_type="skip", day_type="WEEKEND",
    )
    data = load_fallback(fb)
    yt = data["users"]["alice"]["records"]["app:yt"]
    ym = data["users"]["alice"]["records"]["app:ym"]
    assert yt["c"] == 2
    assert yt["eq"]["yt"] == 2
    assert yt["dw"]["WEEKEND"] == 2
    assert ym["sk"]["yt"] == 1

    # Selecting clears skip for that exact query
    record_fallback(
        fb, "alice", "app:ym", "apps", "YT Music", "Audio", "yt", 20, "home", None, None,
        event_type="select", day_type="WEEKEND",
    )
    assert "yt" not in load_fallback(fb)["users"]["alice"]["records"]["app:ym"]["sk"]

    clear_user_recents(None, fb, "alice")
    assert load_fallback(fb)["users"]["alice"]["recents"] == []


def test_plugin_registry_discovery_and_toggle(tmp_path: Path) -> None:
    pdir = tmp_path / "plugins"
    src = pdir / "search-source-google"
    src.mkdir(parents=True)
    (src / "config.yaml").write_text(
        """
slug: search-source-google
name: Google Search Source
kind: search_source
facets:
  - search_provider
search:
  priority: 90
  scopes:
    - google
  supports_instant_answers: false
  synonyms:
    suche: [search, google]
""",
        encoding="utf-8",
    )
    core = pdir / "universal-search"
    core.mkdir(parents=True)
    (core / "config.yaml").write_text("slug: universal-search\nfacets: [search_provider]\n", encoding="utf-8")

    reg = SearchPluginRegistry()
    count = reg.discover_from_plugins_dir(pdir)
    assert count == 1
    assert reg.serialize_state()["active_slugs"] == ["search-source-google"]
    assert reg.merged_synonyms()["suche"] == ["google", "search"]

    reg.register(SearchPluginExtension(plugin_slug="notes", display_name="Notes", priority=40))
    assert len(reg.active_providers()) == 2
    reg.set_enabled("notes", False)
    assert reg.disabled_slugs() == ["notes"]
    assert len(reg.active_providers()) == 1

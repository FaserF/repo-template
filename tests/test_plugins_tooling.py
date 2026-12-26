"""Tests for centralized Plugin Standard v2.0 tooling in repo-template/scripts/."""

from __future__ import annotations

import json
from pathlib import Path

from scripts import plugin_changelog as pc
from scripts import scaffold_plugin as sp
from scripts import validate_plugins as vp


def test_scaffold_and_strict_v2_validation(tmp_path: Path) -> None:
    repo_dir = tmp_path / "custom-repo"
    plugin_dir = sp.scaffold_plugin(
        "my-widget",
        "My Widget",
        "Demo custom widget plugin.",
        repo_dir,
        standalone_repo=True,
        author="Tester",
        repo_url="https://github.com/example/my-widget",
    )
    assert (plugin_dir / "config.yaml").is_file()
    assert (repo_dir / "plugins" / "repository.json").is_file()
    assert (repo_dir / ".github" / "workflows" / "validate-plugins.yml").is_file()
    assert vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False) == []

    # v1.0 must be rejected cleanly (zero backwards compatibility)
    cfg = plugin_dir / "config.yaml"
    cfg.write_text(cfg.read_text(encoding="utf-8").replace('schema_version: "2.0"', 'schema_version: "1.0"'), encoding="utf-8")
    errs = vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False)
    assert any("v1.0 unsupported" in e for e in errs)


def test_plugin_changelog_urls_and_cache(tmp_path: Path) -> None:
    assert pc.parse_commit_type("feat(store): custom repo") == "feat"
    assert pc.parse_commit_type("fix: bad url") == "fix"
    assert pc.parse_commit_type("Docs polish") == "change"

    urls = pc.build_plugin_urls(
        "homeassistant",
        "plugins/homeassistant",
        "https://github.com/FaserF/smarthome-launcher",
        "https://faserf.github.io/smarthome-launcher",
    )
    assert urls["store_url"] == "https://faserf.github.io/smarthome-launcher/store/homeassistant/"
    assert urls["docs_url"] == urls["store_url"]
    assert urls["my_url"] == "https://faserf.github.io/smarthome-launcher/my/?redirect=plugin&slug=homeassistant"
    assert urls["app_link"] == "faserf-app://store/plugin/homeassistant"

    repo_dir = tmp_path / "repo"
    sp.scaffold_plugin(
        "alpha-plugin",
        "Alpha Plugin",
        "Sample.",
        repo_dir,
        standalone_repo=True,
        repo_url="https://github.com/example/alpha-plugin",
    )
    cache = pc.generate_changelog_cache(
        repo_dir,
        site_url="https://example.github.io/alpha-plugin",
    )
    assert cache["schema_version"] == "2.0"
    assert "alpha-plugin" in cache["plugins"]
    (repo_dir / "plugins" / "changelog-cache.json").write_text(
        json.dumps(cache, indent=2) + "\n",
        encoding="utf-8",
    )
    assert vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False, require_changelog_cache=True) == []

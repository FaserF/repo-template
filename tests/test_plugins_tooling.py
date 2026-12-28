"""Tests for centralized Plugin Standard v2.0 tooling in repo-template/scripts/."""

from __future__ import annotations

import json
from pathlib import Path

from scripts import generate_plugins_catalog as gpc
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

    # v1.0 and v2.0 must be rejected cleanly (zero backwards compatibility)
    cfg = plugin_dir / "config.yaml"
    cfg.write_text(cfg.read_text(encoding="utf-8").replace('schema_version: "2.1"', 'schema_version: "1.0"'), encoding="utf-8")
    errs = vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False)
    assert any("v1.0/v2.0 unsupported" in e for e in errs)
    cfg.write_text(cfg.read_text(encoding="utf-8").replace('schema_version: "1.0"', 'schema_version: "2.0"'), encoding="utf-8")
    errs_v2 = vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False)
    assert any("v1.0/v2.0 unsupported" in e for e in errs_v2)


def test_plugin_changelog_urls_and_cache(tmp_path: Path) -> None:
    assert pc.parse_commit_type("feat(store): custom repo") == "feat"
    assert pc.parse_commit_type("fix: bad url") == "fix"
    assert pc.parse_commit_type("Docs polish") == "change"

    urls = pc.build_plugin_urls(
        "homeassistant",
        "plugins/homeassistant",
        "https://github.com/FaserF/Cevlon",
        "https://faserf.github.io/Cevlon",
    )
    assert urls["store_url"] == "https://faserf.github.io/Cevlon/store/homeassistant/"
    assert urls["docs_url"] == urls["store_url"]
    assert urls["my_url"] == "https://faserf.github.io/Cevlon/my/?redirect=plugin&slug=homeassistant"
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
    assert cache["schema_version"] == "2.1"
    assert "alpha-plugin" in cache["plugins"]
    (repo_dir / "plugins" / "changelog-cache.json").write_text(
        json.dumps(cache, indent=2) + "\n",
        encoding="utf-8",
    )
    assert vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False, require_changelog_cache=True) == []


def test_validate_plugin_docs_quality_and_branding(tmp_path: Path) -> None:
    repo_dir = tmp_path / "doc-repo"
    plugin_dir = sp.scaffold_plugin(
        "doc-check",
        "Doc Check",
        "Validates README and DOCS rules.",
        repo_dir,
        standalone_repo=True,
    )
    assert vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False) == []

    (plugin_dir / "README.md").write_text("# Doc Check\n\nToo short.\n", encoding="utf-8")
    (plugin_dir / "DOCS.md").write_text("# Doc Check\n\nLegacy Smart Home Launcher TODO.\n", encoding="utf-8")
    errs = vp.validate_plugins_dir(repo_dir / "plugins", validate_examples=False)
    assert any("README.md: too short" in e for e in errs)
    assert any("DOCS.md: too short" in e for e in errs)
    assert any("unresolved placeholder" in e for e in errs)
    assert any("legacy brand name" in e for e in errs)
    assert any("missing a setup/prerequisites/installation" in e for e in errs)


def test_generate_plugins_catalog_deterministic_check(tmp_path: Path) -> None:
    repo_dir = tmp_path / "cat-repo"
    sp.scaffold_plugin(
        "alpha-app",
        "Alpha App",
        "First sample plugin.",
        repo_dir,
        standalone_repo=True,
    )
    out_file = repo_dir / "docs" / "reference" / "plugins-catalog.md"
    assert gpc.main(["--plugins-dir", str(repo_dir / "plugins"), "--output", str(out_file)]) == 0
    content = out_file.read_text(encoding="utf-8")
    assert "`alpha-app`" in content
    assert "All **1 official modular plugins**" in content
    assert gpc.main(["--plugins-dir", str(repo_dir / "plugins"), "--output", str(out_file), "--check"]) == 0

    out_file.write_text(content + "\n<!-- drift -->\n", encoding="utf-8")
    assert gpc.main(["--plugins-dir", str(repo_dir / "plugins"), "--output", str(out_file), "--check"]) == 1

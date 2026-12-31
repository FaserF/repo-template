"""Tests for scripts/render_readme.py."""

from __future__ import annotations

import json
from pathlib import Path

from scripts.render_readme import is_readme_managed, main, render_readme


def test_render_ha_integration_readme_with_custom_sections(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "hermes-repo.yml").write_text(
        "type: ha-integration\n"
        "ha_integration:\n"
        "  domain: openwrt\n"
        "readme:\n"
        "  managed: true\n"
        "  repo_name: ha-openwrt\n"
        "  title: OpenWrt (for Home Assistant)\n"
        "  tagline: Native OpenWrt integration.\n"
        "  docs_url: https://faserf.github.io/ha-openwrt/\n",
        encoding="utf-8",
    )
    (gh / "readme-sections.md").write_text(
        "## ✨ Features\n\n- Fast Ubus polling\n",
        encoding="utf-8",
    )

    assert is_readme_managed(tmp_path) is True
    rendered = render_readme(tmp_path)
    assert "# OpenWrt (for Home Assistant)" in rendered
    assert "<!-- ha-marketplace:exclude-start -->" in rendered
    assert "config_flow_start/?domain=openwrt" in rendered
    assert "<!-- readme:custom-start -->\n## ✨ Features" in rendered
    assert "## ❤️ Support This Project" in rendered
    assert "## 📦 Installation" in rendered
    assert "## 🤖 Autonomous Agent Commands" not in rendered

    assert main(["--root", str(tmp_path), "--write"]) == 0
    assert main(["--root", str(tmp_path), "--check"]) == 0

    # Tamper README -> check fails
    (tmp_path / "README.md").write_text("# Drifted\n", encoding="utf-8")
    assert main(["--root", str(tmp_path), "--check"]) == 1


def test_unmanaged_repo_skips_check(tmp_path: Path) -> None:
    (tmp_path / "README.md").write_text("# Custom\n", encoding="utf-8")
    assert is_readme_managed(tmp_path) is False
    assert main(["--root", str(tmp_path), "--check"]) == 0


def test_readme_default_managed_and_safe_migration(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "hermes-repo.yml").write_text("type: python\n", encoding="utf-8")
    (tmp_path / "README.md").write_text(
        "# Legacy Tool\n\n[![CI](https://example.com/badge.svg)](https://example.com)\n\n## Usage\n\nRun `tool`.\n",
        encoding="utf-8",
    )

    assert is_readme_managed(tmp_path) is True
    rendered = render_readme(tmp_path)
    assert (
        "<!-- readme:custom-start -->\n## Usage\n\nRun `tool`.\n<!-- readme:custom-end -->"
        in rendered
    )

    (gh / "hermes-repo.yml").write_text(
        "type: python\nreadme:\n  managed: false\n", encoding="utf-8"
    )
    assert is_readme_managed(tmp_path) is False


def test_renovate_template_rule_grouped_custom_manager(tmp_path: Path) -> None:
    import json

    from scripts.fleet_sync import (
        RENOVATE_PRESET,
        SyncChangeSet,
        ensure_renovate_template_rule,
    )

    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    custom_mgr = {
        "customType": "regex",
        "description": "Repo-specific custom dep",
        "managerFilePatterns": ["/^Dockerfile$/"],
        "matchStrings": ["ARG FOO=(?<currentValue>[^\\s]+)"],
        "depNameTemplate": "foo/bar",
        "datasourceTemplate": "github-releases",
    }
    (gh / "renovate.json").write_text(
        json.dumps({"packageRules": [], "customManagers": [custom_mgr]}),
        encoding="utf-8",
    )
    (tmp_path / "renovate.json").write_text("{}", encoding="utf-8")
    changes = SyncChangeSet(repo_full_name="FaserF/example", repo_type="python")
    ensure_renovate_template_rule(tmp_path, changes)

    assert not (tmp_path / "renovate.json").exists()
    cfg = json.loads((gh / "renovate.json").read_text(encoding="utf-8"))
    assert cfg["extends"] == [RENOVATE_PRESET]
    assert cfg["customManagers"] == [custom_mgr]


def test_readme_addon_and_sponsors_opt_in_behavior(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    # 3rd-party owner: sponsors default off
    (gh / "hermes-repo.yml").write_text(
        "type: ha-addon\nreadme:\n  owner: SomeDev\n  repo_name: my-addons\n",
        encoding="utf-8",
    )
    rendered_ext = render_readme(tmp_path)
    assert "Stable Channel" in rendered_ext
    assert "supervisor_add_addon_repository" in rendered_ext
    assert "## ❤️ Support This Project" not in rendered_ext

    # Explicit sponsor opt-in for 3rd-party
    (gh / "hermes-repo.yml").write_text(
        "type: ha-addon\nsponsors:\n  enabled: true\n  github: SomeDev\nreadme:\n  owner: SomeDev\n  repo_name: my-addons\n",
        encoding="utf-8",
    )
    rendered_sp = render_readme(tmp_path)
    assert "https://github.com/sponsors/SomeDev" in rendered_sp
    assert "## 🧭 Quick Links" in rendered_sp


def test_pages_schema_and_reusable_workflow_contract() -> None:
    repo_root = Path(__file__).resolve().parent.parent
    schema = json.loads(
        (repo_root / "pages-template" / "schema" / "pages.schema.json").read_text(
            encoding="utf-8"
        )
    )
    assert "properties" in schema
    for key in ("site", "type", "theme", "hero", "content", "features"):
        assert key in schema["properties"]

    wf = (repo_root / ".github" / "workflows" / "reusable-pages.yml").read_text(
        encoding="utf-8"
    )
    for inp in (
        "config_path:",
        "repo_type:",
        "site_title:",
        "accent_color:",
        "docs_dir:",
        "custom_domain:",
        "template_ref:",
        "node_version:",
    ):
        assert inp in wf
    assert "actions/upload-pages-artifact" in wf
    assert "actions/deploy-pages" in wf


def test_dynamic_banners_and_docs_deeplinks(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    docs = tmp_path / "docs"
    docs.mkdir(parents=True)
    (docs / "faq.md").write_text("# FAQ\n", encoding="utf-8")
    (docs / "configuration.md").write_text("# Configuration\n", encoding="utf-8")
    (tmp_path / "CHANGELOG.md").write_text("# Changelog\n", encoding="utf-8")

    # Capsule banner + ha-integration + dynamic Starlight subpage links + unified store hub
    (gh / "repo-config.yml").write_text(
        "type: ha-integration\n"
        "ha_integration:\n"
        "  domain: demo\n"
        "pages:\n"
        "  enabled: true\n"
        "readme:\n"
        "  owner: FaserF\n"
        "  repo_name: ha-demo\n"
        "  title: Demo Integration\n"
        "  tagline: Dynamic banner test.\n"
        "  banner:\n"
        "    mode: capsule\n",
        encoding="utf-8",
    )
    rendered = render_readme(tmp_path)
    assert "capsule-render.vercel.app" not in rendered
    assert "https://opengraph.githubassets.com/1/FaserF/ha-demo" in rendered
    assert "managed_by-Hermes_Fleet_AI" not in rendered
    assert "| :--- | :--- | :--- | :--- |" not in rendered
    assert " · " in rendered
    assert "https://faserf.github.io/hassio-addons/store/" in rendered
    assert "## 🌐 FaserF Ecosystem" in rendered
    assert "https://fabiseitz.de/ha" not in rendered
    assert "https://faserf.github.io/ha-demo/faq/" in rendered
    assert "https://faserf.github.io/ha-demo/configuration/" in rendered
    assert "https://faserf.github.io/ha-demo/changelog/" in rendered
    assert "https://github.com/sponsors/FaserF" in rendered
    assert "## 📖 Website, Live Demo & Documentation" in rendered

    # GitHub OpenGraph banner mode
    (gh / "repo-config.yml").write_text(
        "type: jellyfin-plugin\n"
        "readme:\n"
        "  owner: FaserF\n"
        "  repo_name: jellyfin-demo\n"
        "  banner:\n"
        "    mode: github\n",
        encoding="utf-8",
    )
    rendered_gh = render_readme(tmp_path)
    assert "https://opengraph.githubassets.com/1/FaserF/jellyfin-demo" in rendered_gh
    assert "Jellyfin Dashboard → Plugins → Repositories" in rendered_gh


def test_repo_slug_guard_and_bom_cleanup(tmp_path: Path, monkeypatch) -> None:
    monkeypatch.setenv("GITHUB_REPOSITORY", "FaserF/repo-template")
    fake_checkout = tmp_path / "repo"
    gh = fake_checkout / ".github"
    gh.mkdir(parents=True)
    (gh / "repo-config.yml").write_text(
        "type: python\nreadme:\n  owner: FaserF\n  repo_name: AegisBot\n",
        encoding="utf-8",
    )
    (fake_checkout / "README.md").write_text(
        '\ufeff<p align="center"><img src="logo.png"></p>\n\n# AegisBot\n\n## Features\n\n- Guard groups\n',
        encoding="utf-8",
    )
    rendered = render_readme(fake_checkout)
    assert "# AegisBot" in rendered
    assert "# repo\n" not in rendered
    assert "\ufeff" not in rendered
    assert "FaserF/repo-template" not in rendered
    assert "## Features\n\n- Guard groups" in rendered


def test_repo_slug_preserves_dots(tmp_path: Path, monkeypatch) -> None:
    import subprocess

    from scripts.readme_sections import _detect_repo_slug

    class _FakeCompleted:
        stdout = "https://github.com/FaserF/fabiseitz.de.git\n"

    monkeypatch.setattr(subprocess, "run", lambda *a, **kw: _FakeCompleted())
    assert _detect_repo_slug(tmp_path, "fabiseitz.de", {}) == "FaserF/fabiseitz.de"


def test_private_repo_and_no_releases_badges_and_reconcile(tmp_path: Path) -> None:
    from scripts.check_readme_parity import check_readme_standards
    from scripts.readme_sections import reconcile_readme_config

    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (tmp_path / "LICENSE").write_text(
        "MIT License\n\nPermission is hereby granted, free of charge",
        encoding="utf-8",
    )
    wf_dir = gh / "workflows"
    wf_dir.mkdir()
    (wf_dir / "ci.yml").write_text("name: CI\n", encoding="utf-8")

    cfg = {
        "type": "python",
        "readme": {
            "docs_url": "https://github.com/apps/faserf-hermes-agent",
            "banner": {"mode": "capsule"},
        },
    }
    notes = reconcile_readme_config(
        tmp_path,
        "FaserF/secret-tool",
        "python",
        cfg,
        repo_meta={"isPrivate": True, "latestRelease": None},
    )
    assert notes
    assert cfg["private"] is True
    assert cfg["readme"]["has_releases"] is False
    assert "docs_url" not in cfg["readme"]
    assert cfg["readme"]["banner"]["mode"] == "none"

    import yaml

    (gh / "repo-config.yml").write_text(yaml.safe_dump(cfg), encoding="utf-8")
    rendered = render_readme(tmp_path)
    assert "opengraph.githubassets.com" not in rendered
    assert "capsule-render.vercel.app" not in rendered
    assert "img.shields.io/github/" not in rendered
    assert "visibility-private" in rendered
    assert "license-MIT-blue" in rendered
    assert "managed_by-Hermes_Fleet_AI" not in rendered
    assert check_readme_standards(tmp_path, rendered) == []
    assert check_readme_standards(
        tmp_path, "![b](https://capsule-render.vercel.app/api?text=x)"
    )

    # Transition private -> public and publish first release
    cfg2_notes = reconcile_readme_config(
        tmp_path,
        "FaserF/secret-tool",
        "python",
        cfg,
        repo_meta={"isPrivate": False, "latestRelease": {"tagName": "v1.0.0"}},
    )
    assert cfg2_notes
    assert "private" not in cfg
    assert cfg["readme"]["has_releases"] is True


def test_migrates_legacy_hermes_repo_yml_to_repo_config_yml(tmp_path: Path) -> None:
    from scripts.fleet_sync import SyncChangeSet
    from scripts.fleet_template_sync import _sync_hermes_repo_yml

    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "hermes-repo.yml").write_text(
        "type: python\npages:\n  enabled: true\n", encoding="utf-8"
    )
    changes = SyncChangeSet(repo_full_name="FaserF/example", repo_type="python")
    _sync_hermes_repo_yml(gh, "FaserF/example", "python", changes)

    assert not (gh / "hermes-repo.yml").exists()
    assert (gh / "repo-config.yml").is_file()
    assert "pages:" in (gh / "repo-config.yml").read_text(encoding="utf-8")


def test_auto_body_escapes_table_pipes_in_code_spans(tmp_path: Path) -> None:
    from scripts.readme_auto_body import _escape_md_cell, build_auto_body

    (tmp_path / "config.yaml").write_text(
        "name: Pipe Test\n"
        "slug: pipe_test\n"
        "options:\n"
        "  log_level: 'debug|info'\n"
        "schema:\n"
        "  log_level: list(debug|info|warning)\n"
        "  mode: str\n",
        encoding="utf-8",
    )
    body = build_auto_body(
        tmp_path,
        {"type": "ha-addon"},
        repo_slug="FaserF/pipe-test",
        repo_name="pipe-test",
        repo_type="ha-addon",
        tagline="Pipe escaping test.",
    )
    assert r"`list(debug\|info\|warning)`" in body
    assert r"Default: `debug\|info`" in body
    assert _escape_md_cell(r"raw|pipe and pre\|escaped" + "\nline2") == (
        r"raw\|pipe and pre\|escaped line2"
    )


def test_render_readme_emojis_opt_out(tmp_path: Path) -> None:
    from scripts.render_readme import render_readme

    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "repo-config.yml").write_text(
        "type: python\nreadme:\n  mode: auto\n  emojis: false\n  title: Clean Demo\n",
        encoding="utf-8",
    )
    rendered = render_readme(tmp_path)
    assert "## Overview" in rendered
    assert "## Troubleshooting" in rendered
    assert "## Contributing" in rendered
    assert "## License" in rendered
    assert "## Quick Links" in rendered
    assert "## 🏗️ Overview" not in rendered
    assert "[✨ Features]" not in rendered

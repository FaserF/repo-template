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
    assert "## 🤖 Autonomous Agent Commands" in rendered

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
    assert "<!-- readme:custom-start -->\n## Usage\n\nRun `tool`.\n<!-- readme:custom-end -->" in rendered

    (gh / "hermes-repo.yml").write_text("type: python\nreadme:\n  managed: false\n", encoding="utf-8")
    assert is_readme_managed(tmp_path) is False


def test_renovate_template_rule_grouped_custom_manager(tmp_path: Path) -> None:
    import json

    from scripts.template_sync_lib import SyncChangeSet, ensure_renovate_template_rule

    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "renovate.json").write_text(json.dumps({"packageRules": []}), encoding="utf-8")
    changes = SyncChangeSet(repo_full_name="FaserF/example", repo_type="python")
    ensure_renovate_template_rule(tmp_path, changes)

    cfg = json.loads((gh / "renovate.json").read_text(encoding="utf-8"))
    assert any(r.get("groupName") == "FaserF/repo-template" for r in cfg["packageRules"])
    assert any(m.get("depNameTemplate") == "FaserF/repo-template" for m in cfg["customManagers"])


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
    schema = json.loads((repo_root / "pages-template" / "schema" / "pages.schema.json").read_text(encoding="utf-8"))
    assert "properties" in schema
    for key in ("site", "type", "theme", "hero", "content", "features"):
        assert key in schema["properties"]

    wf = (repo_root / ".github" / "workflows" / "reusable-pages.yml").read_text(encoding="utf-8")
    for inp in ("config_path:", "repo_type:", "site_title:", "accent_color:", "docs_dir:", "custom_domain:", "template_ref:", "node_version:"):
        assert inp in wf
    assert "actions/upload-pages-artifact" in wf
    assert "actions/deploy-pages" in wf


def test_migrates_legacy_hermes_repo_yml_to_repo_config_yml(tmp_path: Path) -> None:
    from scripts.fleet_template_sync import _sync_hermes_repo_yml
    from scripts.template_sync_lib import SyncChangeSet

    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "hermes-repo.yml").write_text("type: python\npages:\n  enabled: true\n", encoding="utf-8")
    changes = SyncChangeSet(repo_full_name="FaserF/example", repo_type="python")
    _sync_hermes_repo_yml(gh, "FaserF/example", "python", changes)

    assert not (gh / "hermes-repo.yml").exists()
    assert (gh / "repo-config.yml").is_file()
    assert "pages:" in (gh / "repo-config.yml").read_text(encoding="utf-8")

"""Tests for scripts/render_readme.py."""

from __future__ import annotations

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


def test_render_pages_live_repo_template_docs(tmp_path: Path) -> None:
    from scripts.render_pages import build_pages

    repo_root = Path(__file__).resolve().parent.parent
    built = build_pages(repo_root, tmp_path, check_links=True)
    assert "index.html" in built
    assert "PRESETS.html" in built
    assert "CONFIGURATION.html" in built
    assert (tmp_path / "assets" / "styles.css").is_file()
    assert (tmp_path / "search-index.json").is_file()


def test_render_pages_jekyll_frontmatter_nested_docs_and_assets(tmp_path: Path) -> None:
    from scripts.render_pages import build_pages

    repo = tmp_path / "repo"
    (repo / ".github").mkdir(parents=True)
    (repo / "docs" / "examples").mkdir(parents=True)
    (repo / "docs" / "images").mkdir(parents=True)
    (repo / ".github" / "hermes-repo.yml").write_text("type: go\npages:\n  enabled: true\n", encoding="utf-8")
    (repo / "README.md").write_text("# My Service\n\nHello.\n", encoding="utf-8")
    (repo / "docs" / "guide.md").write_text("---\ntitle: Custom Guide\nlayout: default\n---\nBody text.\n", encoding="utf-8")
    (repo / "docs" / "examples" / "sample.md").write_text("# Sample\n\nNested.\n", encoding="utf-8")
    (repo / "docs" / "images" / "logo.png").write_bytes(b"png")

    out = tmp_path / "site"
    built = build_pages(repo, out, check_links=True)
    assert "index.html" in built
    assert "guide.html" in built
    assert "examples/sample.html" in built
    assert "Custom Guide" in (out / "guide.html").read_text(encoding="utf-8")
    assert "layout: default" not in (out / "guide.html").read_text(encoding="utf-8")
    assert "../assets/styles.css" in (out / "examples" / "sample.html").read_text(encoding="utf-8")
    assert (out / "assets" / "faserf-tokens.css").is_file()
    assert (out / "images" / "logo.png").is_file()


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


def test_render_pages_raw_html_and_telegram_widgets(tmp_path: Path) -> None:
    from scripts.render_pages import build_pages

    repo = tmp_path / "tcl-demo"
    (repo / ".github").mkdir(parents=True)
    (repo / "docs" / "assets").mkdir(parents=True)
    (repo / ".github" / "repo-config.yml").write_text(
        "type: generic\npages:\n  enabled: true\n  widgets:\n    telegram_auth: true\n    telegram_embed: true\n",
        encoding="utf-8",
    )
    (repo / "docs" / "assets" / "favicon.png").write_bytes(b"ico")
    (repo / "docs" / "assets" / "logo.png").write_bytes(b"logo")
    (repo / "docs" / "index.md").write_text(
        '# Demo\n\n<div class="telegram-widget" data-post="tclupdates/210"></div>\n',
        encoding="utf-8",
    )
    (repo / "docs" / "admin.md").write_text(
        '# Admin\n\n<div id="auth-gate">Gate</div>\n<div id="admin-content">Secret</div>\n',
        encoding="utf-8",
    )

    out = tmp_path / "site"
    build_pages(repo, out, check_links=True)
    idx_html = (out / "index.html").read_text(encoding="utf-8")
    assert '<div class="telegram-widget" data-post="tclupdates/210"></div>' in idx_html
    assert "assets/telegram-widgets.js" in idx_html
    assert "assets/telegram-auth.js" in idx_html
    assert "assets/favicon.png" in idx_html
    assert (out / "assets" / "telegram-widgets.js").is_file()
    assert (out / "assets" / "telegram-auth.js").is_file()


def test_render_pages_mermaid_and_svg_favicon(tmp_path: Path) -> None:
    from scripts.render_pages import build_pages

    repo = tmp_path / "wa-demo"
    (repo / ".github").mkdir(parents=True)
    (repo / "docs").mkdir(parents=True)
    (repo / ".github" / "repo-config.yml").write_text("type: ha-integration\npages:\n  enabled: true\n", encoding="utf-8")
    (repo / "docs" / "favicon.svg").write_text("<svg/>", encoding="utf-8")
    (repo / "docs" / "index.md").write_text("# Flow\n\n```mermaid\ngraph LR\nA-->B\n```\n", encoding="utf-8")

    out = tmp_path / "site"
    build_pages(repo, out, check_links=True)
    idx_html = (out / "index.html").read_text(encoding="utf-8")
    assert '<div class="mermaid">' in idx_html
    assert "mermaid.esm.min.mjs" in idx_html
    assert "favicon.svg" in idx_html

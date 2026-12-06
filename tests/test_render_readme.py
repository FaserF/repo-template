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

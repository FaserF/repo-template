"""Tests for scripts/readme_introspect.py, auto-mode render_readme.py, and check_readme_parity.py."""

from __future__ import annotations

import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

from check_readme_parity import check_readme_links, check_repo_parity  # noqa: E402
from render_readme import main as render_main  # noqa: E402
from render_readme import render_readme  # noqa: E402


def test_auto_mode_readme_generation_and_parity(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    comp = tmp_path / "custom_components" / "demo_hub"
    comp.mkdir(parents=True)
    (comp / "manifest.json").write_text(
        json.dumps(
            {
                "domain": "demo_hub",
                "name": "Demo Hub",
                "version": "1.2.3",
                "iot_class": "local_polling",
                "dependencies": ["mqtt"],
            }
        ),
        encoding="utf-8",
    )
    (comp / "strings.json").write_text(
        json.dumps(
            {
                "config": {
                    "step": {"user": {"data": {"host": "Server Host"}}},
                    "error": {"cannot_connect": "Unable to reach host"},
                }
            }
        ),
        encoding="utf-8",
    )
    (comp / "services.yaml").write_text("refresh: {}\n", encoding="utf-8")
    (tmp_path / "LICENSE").write_text("MIT\n", encoding="utf-8")
    (tmp_path / "SECURITY.md").write_text("# Security\n", encoding="utf-8")
    (gh / "repo-config.yml").write_text(
        "type: ha-integration\n"
        "ha_integration:\n"
        "  domain: demo_hub\n"
        "readme:\n"
        "  managed: true\n"
        "  mode: auto\n"
        "  owner: FaserF\n"
        "  repo_name: ha-demo-hub\n"
        "  title: Demo Hub\n"
        "  tagline: Introspected demo integration.\n",
        encoding="utf-8",
    )

    rendered = render_readme(tmp_path)
    assert "<!-- readme:auto-start -->" in rendered
    assert "## 🏗️ Overview" in rendered
    assert "## 📋 Prerequisites" in rendered
    assert "## 🚀 Quickstart" in rendered
    assert "`host`" in rendered
    assert "`demo_hub.refresh`" in rendered
    assert "MQTT Discovery" in rendered
    assert "## 🛠️ Troubleshooting" in rendered

    assert render_main(["--root", str(tmp_path), "--write"]) == 0
    assert check_repo_parity(tmp_path, require_auto_sections=True) == []


def test_check_readme_links_ignores_jinja_and_catches_broken(tmp_path: Path) -> None:
    (tmp_path / "exists.md").write_text("ok\n", encoding="utf-8")
    text = "[ok](exists.md) [tpl]({{ var }}) [bad](missing.md)"
    errs = check_readme_links(tmp_path, text)
    assert len(errs) == 1
    assert "missing.md" in errs[0]


def test_jellyfin_plugin_detects_dotnet_major_from_csproj(tmp_path: Path) -> None:
    gh = tmp_path / ".github"
    gh.mkdir(parents=True)
    (gh / "repo-config.yml").write_text(
        "type: jellyfin-plugin\n"
        "readme:\n"
        "  managed: true\n"
        "  mode: auto\n"
        "  owner: FaserF\n"
        "  repo_name: jellyfin-demo\n"
        "  title: jellyfin-demo\n"
        "  tagline: Demo plugin.\n",
        encoding="utf-8",
    )
    proj = tmp_path / "Jellyfin.Plugin.Demo"
    proj.mkdir()
    (proj / "Jellyfin.Plugin.Demo.csproj").write_text(
        "<Project><PropertyGroup><TargetFramework>net10.0</TargetFramework></PropertyGroup></Project>\n",
        encoding="utf-8",
    )
    (tmp_path / "LICENSE").write_text("MIT\n", encoding="utf-8")
    (tmp_path / "SECURITY.md").write_text("# Security\n", encoding="utf-8")

    rendered = render_readme(tmp_path)
    assert ".NET 10 SDK (only when building from source)" in rendered
    assert ".NET 8 SDK" not in rendered

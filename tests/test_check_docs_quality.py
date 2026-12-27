"""Tests for scripts/check_docs_quality.py and scripts/docs_quality_rules.py."""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "scripts"))

from check_docs_quality import check_repo  # noqa: E402


def _rule_ids(tmp_path: Path) -> set[str]:
    return {v.rule_id for v in check_repo(tmp_path)}


def _setup_repo(tmp_path: Path, readme: str, *, lic: str = "MIT License\nPermission is hereby granted, free of charge") -> None:
    (tmp_path / "LICENSE").write_text(lic, encoding="utf-8")
    wf = tmp_path / ".github" / "workflows"
    wf.mkdir(parents=True, exist_ok=True)
    (wf / "ci.yml").write_text("name: CI\n", encoding="utf-8")
    (tmp_path / ".github" / "repo-config.yml").write_text(
        "type: generic\nreadme:\n  owner: FaserF\n  repo_name: demo-app\n",
        encoding="utf-8",
    )
    (tmp_path / "README.md").write_text(readme, encoding="utf-8")


def test_clean_readme_passes_all_rules(tmp_path: Path) -> None:
    readme = (
        "# Demo App\n\n"
        "[![CI](https://img.shields.io/github/actions/workflow/status/FaserF/demo-app/ci.yml?label=CI&style=flat-square)](https://github.com/FaserF/demo-app/actions/workflows/ci.yml)\n"
        "[![License](https://img.shields.io/github/license/FaserF/demo-app?style=flat-square)](LICENSE)\n\n"
        "A modular home utility for desktop and web.\n\n"
        "[✨ Features](#-features) · [📄 License](#-license)\n\n"
        "## ✨ Features\n\n"
        "- Syncs settings across local devices.\n\n"
        "## 📄 License\n\n"
        "Distributed under the [MIT License](LICENSE).\n"
    )
    _setup_repo(tmp_path, readme)
    assert check_repo(tmp_path) == []


def test_catches_german_meta_hype_and_volatile_intro(tmp_path: Path) -> None:
    readme = (
        "# Demo App\n\n"
        "A revolutionary Mini-OS Super-App with 58 official plugins (`schema_version: \"2.0\"`).\n\n"
        "## 📸 Showcase\n\n"
        "Sanitized captures with zero personal data: captures via ADB (1080×2400, unconfigured state).\n\n"
        "## ✨ Features\n\n"
        "Übersicht über die Konfiguration und Einrichtung für Benutzer.\n"
    )
    _setup_repo(tmp_path, readme)
    ids = _rule_ids(tmp_path)
    assert {"DOC001", "DOC002", "DOC003", "DOC004"} <= ids


def test_catches_bot_commands_in_readme_and_ignores_code_fences(tmp_path: Path) -> None:
    readme = (
        "# Demo App\n\n"
        "```markdown\n"
        "schema_version: \"2.0\"\n"
        "Sanitized captures with zero personal data\n"
        "```\n\n"
        "## 🤖 Autonomous Agent Commands\n\n"
        "- `@faserf-hermes-agent review`\n"
    )
    _setup_repo(tmp_path, readme)
    ids = _rule_ids(tmp_path)
    assert "DOC005" in ids
    assert "DOC002" not in ids
    assert "DOC004" not in ids


def test_catches_badge_and_link_and_style_violations(tmp_path: Path) -> None:
    readme = (
        "# Demo App\n\n"
        "[![Banner](https://capsule-render.vercel.app/api?text=Hi)](https://example.com)\n"
        "[![CI](https://img.shields.io/github/actions/workflow/status/FaserF/wrong/missing.yml?label=CI&style=flat)](https://example.com)\n"
        "[![Docs](https://img.shields.io/badge/docs-Astro_Starlight-blue?style=flat-square)](https://example.com)\n"
        "[![DL](https://img.shields.io/github/downloads/FaserF/demo-app/latest/x.zip?label=Downloads%20(Current)&style=flat-square)](https://example.com)\n\n"
        "[Broken File](missing.md) · [Bad Anchor](#-nope)\n\n"
        "## Plain Heading Without Emoji\n\n"
        "Distributed under the [MIT License](LICENSE).\n"
    )
    _setup_repo(
        tmp_path,
        readme,
        lic="GNU GENERAL PUBLIC LICENSE\nVersion 3, 29 June 2007\n",
    )
    ids = _rule_ids(tmp_path)
    assert {"BADGE001", "BADGE002", "BADGE003", "LINK001", "LINK002", "STYLE001"} <= ids


def test_private_repo_blocks_dynamic_github_badge(tmp_path: Path) -> None:
    readme = (
        "# Secret\n\n"
        "[![Release](https://img.shields.io/github/v/release/FaserF/demo-app?style=flat-square)](https://github.com/FaserF/demo-app/releases)\n\n"
        "## ✨ Features\n\nPrivate tool.\n"
    )
    _setup_repo(tmp_path, readme)
    (tmp_path / ".github" / "repo-config.yml").write_text(
        "private: true\nreadme:\n  owner: FaserF\n  repo_name: demo-app\n",
        encoding="utf-8",
    )
    assert "BADGE004" in _rule_ids(tmp_path)


def test_tech_tier_allows_schema_version_and_counts(tmp_path: Path) -> None:
    readme = "# Demo\n\n## ✨ Features\n\nClean overview. See [API](docs/api.md).\n"
    _setup_repo(tmp_path, readme)
    docs = tmp_path / "docs"
    docs.mkdir()
    (docs / "api.md").write_text(
        "# API Reference\n\nUses `schema_version: \"2.0\"` with 42 plugins.\n",
        encoding="utf-8",
    )
    assert check_repo(tmp_path) == []

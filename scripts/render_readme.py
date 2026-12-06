#!/usr/bin/env python3
"""Render standardized README.md from .github/hermes-repo.yml and repo-specific sections."""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path
from typing import Any

import yaml

__version__ = "1.0.0"


def _load_hermes_config(repo_root: Path) -> dict[str, Any]:
    cfg_path = repo_root / ".github" / "hermes-repo.yml"
    if not cfg_path.is_file():
        return {}
    data = yaml.safe_load(cfg_path.read_text(encoding="utf-8"))
    return data if isinstance(data, dict) else {}


def _extract_custom_block(readme_path: Path) -> str:
    if not readme_path.is_file():
        return ""
    text = readme_path.read_text(encoding="utf-8")
    m = re.search(
        r"<!--\s*readme:custom-start\s*-->\s*\n(.*?)\n<!--\s*readme:custom-end\s*-->",
        text,
        re.DOTALL,
    )
    return m.group(1).strip() if m else ""


def _build_badges(
    repo_slug: str,
    repo_type: str,
    domain: str,
    docs_url: str,
    zip_name: str,
) -> list[str]:
    badges = [
        f"[![CI](https://github.com/{repo_slug}/actions/workflows/ci.yml/badge.svg)](https://github.com/{repo_slug}/actions/workflows/ci.yml)",
        f"[![GitHub Release](https://img.shields.io/github/v/release/{repo_slug}?style=flat-square)](https://github.com/{repo_slug}/releases)",
        f"[![License](https://img.shields.io/github/license/{repo_slug}.svg?style=flat-square)](LICENSE)",
    ]
    if repo_type == "ha-integration" and domain:
        if zip_name:
            badges.insert(
                1,
                f"[![Downloads (Current release)](https://img.shields.io/github/downloads/{repo_slug}/latest/{zip_name}?label=Downloads%20(Current%20release)&style=flat-square)](https://github.com/{repo_slug}/releases)",
            )
        badges.append(
            f"[![Home Assistant Marketplace (fka HACS)](https://img.shields.io/badge/HA-Marketplace-blue.svg?style=flat-square)](https://my.home-assistant.io/redirect/marketplace_repository/?repository={repo_slug}&category=integration)"
        )
        badges.append(
            f"[![Add to Home Assistant](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain={domain})"
        )
    else:
        badges.append(
            "[![Hermes Agent](https://img.shields.io/badge/managed_by-Hermes_Fleet_AI-blue.svg)](https://github.com/apps/faserf-hermes-agent)"
        )
    if docs_url:
        badges.append(
            f"[![Documentation](https://img.shields.io/badge/docs-Material--MkDocs-blue.svg?style=flat-square)]({docs_url})"
        )
    return badges


def _build_installation(
    repo_slug: str, repo_name: str, repo_type: str, domain: str
) -> str:
    if repo_type == "ha-integration":
        return (
            "<!-- ha-marketplace:exclude-start -->\n"
            "## 📦 Installation\n\n"
            "### Home Assistant Marketplace (fka HACS) (Recommended)\n\n"
            "1. Open **Home Assistant Marketplace** (or **HACS**) in Home Assistant.\n"
            f"2. Search for **{repo_name}** (or add `https://github.com/{repo_slug}` as a custom repository).\n"
            "3. Download the integration and restart Home Assistant.\n"
            f"4. Add the integration via **Settings → Devices & Services → Add Integration** (`{domain or repo_name}`).\n\n"
            "<!-- ha-marketplace:exclude-end -->"
        )
    return (
        "## 📦 Installation & Usage\n\n"
        "```bash\n"
        f"git clone https://github.com/{repo_slug}.git\n"
        f"cd {repo_name}\n"
        "```"
    )


def render_readme(repo_root: Path) -> str:
    """Render standardized README.md content from repository configuration."""
    cfg = _load_hermes_config(repo_root)
    readme_cfg = cfg.get("readme", {}) if isinstance(cfg.get("readme"), dict) else {}
    ha_cfg = (
        cfg.get("ha_integration", {})
        if isinstance(cfg.get("ha_integration"), dict)
        else {}
    )

    repo_name = str(readme_cfg.get("repo_name") or repo_root.resolve().name)
    repo_slug = str(readme_cfg.get("repo_slug") or f"FaserF/{repo_name}")
    repo_type = str(cfg.get("type") or "generic")
    domain = str(ha_cfg.get("domain") or readme_cfg.get("domain") or "")
    title = str(readme_cfg.get("title") or repo_name)
    tagline = str(readme_cfg.get("tagline") or "").strip()
    logo = str(readme_cfg.get("logo") or "").strip()
    docs_url = str(readme_cfg.get("docs_url") or "").strip()
    zip_name = str(readme_cfg.get("zip_name") or (f"{domain}.zip" if domain else ""))
    show_support = bool(readme_cfg.get("show_support", repo_type == "ha-integration"))
    show_agent_commands = bool(readme_cfg.get("show_agent_commands", True))

    parts: list[str] = [f"# {title}"]
    if logo:
        parts.append(
            f'<img src="{logo}" alt="{title} Logo" align="right" width="128" height="128">'
        )

    badges = _build_badges(repo_slug, repo_type, domain, docs_url, zip_name)
    parts.append(
        "<!-- ha-marketplace:exclude-start -->\n"
        + "\n".join(badges)
        + "\n<!-- ha-marketplace:exclude-end -->"
    )

    if tagline:
        parts.append(tagline)

    custom_file = str(
        readme_cfg.get("custom_sections_file") or ".github/readme-sections.md"
    )
    custom_path = repo_root / custom_file
    custom_body = ""
    if custom_path.is_file():
        custom_body = custom_path.read_text(encoding="utf-8").strip()
    else:
        custom_body = _extract_custom_block(repo_root / "README.md")

    if custom_body:
        parts.append(
            "<!-- readme:custom-start -->\n"
            + custom_body
            + "\n<!-- readme:custom-end -->"
        )

    parts.append(_build_installation(repo_slug, repo_name, repo_type, domain))

    if show_support:
        parts.append(
            "## ❤️ Support This Project\n\n"
            "> Donations are completely voluntary and help cover test hardware and maintenance time.\n\n"
            "[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on-GitHub-%23EA4AAA?style=flat-square&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF) "
            "[![PayPal](https://img.shields.io/badge/Donate%20via-PayPal-%2300457C?style=flat-square&logo=paypal&logoColor=white)](https://paypal.me/FaserF)"
        )

    if show_agent_commands:
        parts.append(
            "## 🤖 Autonomous Agent Commands\n\n"
            "Interact with `faserf-hermes-agent[bot]` in issues and pull requests:\n\n"
            "- `@faserf-hermes-agent review` — Request an on-demand automated code review.\n"
            "- `@faserf-hermes-agent resolve` — Request autonomous investigation and bugfix PR generation.\n"
            "- `@faserf-hermes-agent help` — Display supported commands and capabilities."
        )

    parts.append(
        "## 🤝 Contributing\n\n"
        f"Contributions, issues, and feature requests are welcome via the [issues page](https://github.com/{repo_slug}/issues).\n\n"
        "## 📄 License\n\n"
        "Distributed under the [MIT License](LICENSE)."
    )

    return "\n\n".join(parts) + "\n"


def is_readme_managed(repo_root: Path) -> bool:
    """Return True only when .github/hermes-repo.yml opts into readme.managed: true."""
    cfg = _load_hermes_config(repo_root)
    readme_cfg = cfg.get("readme")
    return isinstance(readme_cfg, dict) and bool(readme_cfg.get("managed", False))


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--root", type=Path, default=Path("."), help="Repository root")
    parser.add_argument(
        "--check",
        action="store_true",
        help="Exit 1 if README.md differs from rendered output",
    )
    parser.add_argument(
        "--write", action="store_true", help="Write rendered output to README.md"
    )
    args = parser.parse_args(argv)

    root = args.root.resolve()
    rendered = render_readme(root)
    readme_path = root / "README.md"

    if args.check:
        if not is_readme_managed(root):
            return 0
        current = (
            readme_path.read_text(encoding="utf-8") if readme_path.is_file() else ""
        )
        if current != rendered:
            print(
                "README.md is out of sync with .github/hermes-repo.yml; run scripts/render_readme.py --write",
                file=sys.stderr,
            )
            return 1
        return 0

    if args.write:
        readme_path.write_text(rendered, encoding="utf-8", newline="\n")
        return 0

    print(rendered, end="")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

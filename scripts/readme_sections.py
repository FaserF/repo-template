"""Pure markdown section builders for scripts/render_readme.py."""

from __future__ import annotations

import logging
import os
import re
import subprocess
from pathlib import Path
from typing import Any
from urllib.parse import quote

import yaml

__version__ = "9.2.1"

_LOGGER = logging.getLogger(__name__)

HA_OVERVIEW_URL = "https://fabiseitz.de/ha"
SPONSOR_PAGE_URL = "https://github.com/sponsors/FaserF"
BOGUS_DOCS_URL_SUBSTRINGS: tuple[str, ...] = ("github.com/apps/faserf-hermes-agent",)

TYPE_ACCENTS: dict[str, str] = {
    "ha-integration": "03a9f4",
    "ha-addon": "41bdf5",
    "python": "3b82f6",
    "go": "00add8",
    "flutter": "02569b",
    "android": "3ddc84",
    "jellyfin-plugin": "aa5cc3",
    "web-extension": "f97316",
    "astro": "ff5d01",
    "docker-stack": "2496ed",
    "generic": "03a9f4",
}

DOC_LABEL_MAP: dict[str, str] = {
    "faq": "❓ FAQ",
    "configuration": "⚙️ Configuration",
    "config": "⚙️ Configuration",
    "installation": "📦 Installation",
    "install": "📦 Installation",
    "getting-started": "🚀 Getting Started",
    "quickstart": "🚀 Quick Start",
    "troubleshooting": "🛠️ Troubleshooting",
    "features": "✨ Features",
    "usage": "💡 Usage",
    "api": "🔌 API",
    "development": "🧪 Development",
    "architecture": "🏗️ Architecture",
    "changelog": "📋 Changelog",
    "security": "🛡️ Security",
    "privacy": "🔒 Privacy",
}

PRIORITY_DOC_KEYS = (
    "demo",
    "getting-started",
    "quickstart",
    "installation",
    "install",
    "configuration",
    "config",
    "faq",
    "troubleshooting",
    "usage",
    "features",
    "api",
    "architecture",
    "development",
    "changelog",
    "security",
)


def _load_website_config(repo_root: Path | None) -> dict[str, Any]:
    if repo_root is None:
        return {}
    cfg_path = repo_root / ".website.yml"
    if not cfg_path.is_file():
        return {}
    try:
        data = yaml.safe_load(cfg_path.read_text(encoding="utf-8-sig"))
        return data if isinstance(data, dict) else {}
    except (OSError, yaml.YAMLError) as exc:
        _LOGGER.warning("Failed to parse %s: %s", cfg_path, exc)
        return {}


def _is_website_demo_enabled(repo_root: Path | None) -> bool:
    demo_cfg = _load_website_config(repo_root).get("demo")
    return isinstance(demo_cfg, dict) and demo_cfg.get("enabled") is True


def _detect_ci_workflow(repo_root: Path | None) -> str | None:
    if repo_root is None:
        return "ci.yml"
    wf_dir = repo_root / ".github" / "workflows"
    if not wf_dir.is_dir():
        return None
    for cand in (
        "ci.yml",
        "ci.yaml",
        "ci_orchestrator.yml",
        "test.yml",
        "tests.yml",
        "build.yml",
        "linter.yml",
    ):
        if (wf_dir / cand).is_file():
            return cand
    return None


def sanitize_docs_url(docs_url: str) -> str:
    """Return empty string when docs_url points to a non-documentation app link."""
    cleaned = str(docs_url or "").strip()
    if not cleaned:
        return ""
    lower = cleaned.lower()
    if any(sub in lower for sub in BOGUS_DOCS_URL_SUBSTRINGS):
        return ""
    return cleaned


def _is_private_repo(cfg: dict[str, Any], readme_cfg: dict[str, Any]) -> bool:
    """Return True when the repository is marked private via config or CI env."""
    if cfg.get("private") is True or readme_cfg.get("private") is True:
        return True
    if cfg.get("private") is False or readme_cfg.get("private") is False:
        return False
    return os.environ.get("GITHUB_REPOSITORY_VISIBILITY", "").strip().lower() == "private"


def _detect_license_label(repo_root: Path | None) -> str:
    """Best-effort offline license label for static private-repo badges."""
    if repo_root is None:
        return ""
    pkg_json = repo_root / "package.json"
    if pkg_json.is_file():
        m = re.search(r'"license"\s*:\s*"([^"]+)"', pkg_json.read_text(encoding="utf-8-sig", errors="ignore"))
        if m:
            return m.group(1).strip()
    for name in ("LICENSE", "LICENSE.md", "LICENSE.txt"):
        lic = repo_root / name
        if not lic.is_file():
            continue
        head = lic.read_text(encoding="utf-8-sig", errors="ignore")[:800].lower()
        if "mit license" in head or "permission is hereby granted, free of charge" in head:
            return "MIT"
        if "apache license" in head and "version 2.0" in head:
            return "Apache-2.0"
        if "gnu general public license" in head:
            return "GPL-3.0" if "version 3" in head else "GPL"
        if "bsd 3-clause" in head:
            return "BSD-3-Clause"
        if "isc license" in head:
            return "ISC"
    return ""


def _build_banner(
    repo_slug: str,
    title: str,
    tagline: str,
    repo_type: str,
    readme_cfg: dict[str, Any],
    *,
    is_private: bool = False,
) -> str:
    del tagline, repo_type
    raw = readme_cfg.get("banner")
    if raw is False or is_private:
        return ""
    cfg = raw if isinstance(raw, dict) else {}
    mode = str(cfg.get("mode") or "github").strip().lower()
    if mode == "none":
        return ""
    if mode == "custom":
        url = str(cfg.get("url") or "").strip()
        return (
            f'<p align="center">\n  <img src="{url}" alt="{title} Banner" width="100%">\n</p>'
            if url
            else ""
        )
    # Retired 'capsule' mode automatically upgrades to GitHub OpenGraph preview on public repos.
    if "/" not in repo_slug:
        return ""
    url = f"https://opengraph.githubassets.com/1/{repo_slug}"
    return f'<p align="center">\n  <img src="{url}" alt="{title} Banner" width="100%">\n</p>'


def _build_badges(
    repo_slug: str,
    repo_type: str,
    domain: str,
    docs_url: str,
    zip_name: str,
    repo_root: Path | None = None,
    has_releases: bool = True,
    *,
    is_private: bool = False,
) -> list[str]:
    badges: list[str] = []
    docs_url = sanitize_docs_url(docs_url)
    if is_private:
        badges.append(
            "![Private](https://img.shields.io/badge/visibility-private-6b7280?style=flat-square)"
        )
        lic_label = _detect_license_label(repo_root)
        if lic_label:
            encoded_lic = quote(lic_label, safe="")
            badges.append(
                f"[![License](https://img.shields.io/badge/license-{encoded_lic}-blue?style=flat-square)](LICENSE)"
            )
    else:
        ci_wf = _detect_ci_workflow(repo_root)
        if ci_wf:
            badges.append(
                f"[![CI](https://img.shields.io/github/actions/workflow/status/{repo_slug}/{ci_wf}?label=CI&style=flat-square)](https://github.com/{repo_slug}/actions/workflows/{ci_wf})"
            )
        if has_releases:
            badges.append(
                f"[![GitHub Release](https://img.shields.io/github/v/release/{repo_slug}?style=flat-square)](https://github.com/{repo_slug}/releases)"
            )
        else:
            badges.append(
                f"[![Last Commit](https://img.shields.io/github/last-commit/{repo_slug}?style=flat-square)](https://github.com/{repo_slug}/commits)"
            )
        badges.append(
            f"[![License](https://img.shields.io/github/license/{repo_slug}.svg?style=flat-square)](LICENSE)"
        )
    if repo_type == "ha-integration" and domain:
        if zip_name and not is_private and has_releases:
            badges.insert(
                1,
                f"[![Downloads (Current release)](https://img.shields.io/github/downloads/{repo_slug}/latest/{zip_name}?label=Downloads%20(Current%20release)&style=flat-square)](https://github.com/{repo_slug}/releases)",
            )
        if not is_private:
            badges.append(
                f"[![Home Assistant Marketplace (fka HACS)](https://img.shields.io/badge/HA-Marketplace-blue.svg?style=flat-square)](https://my.home-assistant.io/redirect/marketplace_repository/?repository={repo_slug}&category=integration)"
            )
        badges.append(
            f"[![Add to Home Assistant](https://my.home-assistant.io/badges/config_flow_start.svg)](https://my.home-assistant.io/redirect/config_flow_start/?domain={domain})"
        )
    if docs_url:
        has_website_yml = (
            repo_root is not None and (repo_root / ".website.yml").is_file()
        )
        if docs_url.rstrip("/") == HA_OVERVIEW_URL:
            label = "All_HA_Projects"
        elif has_website_yml:
            label = "Astro_7_Flagship"
        else:
            label = "Astro_Starlight"
        badges.append(
            f"[![Documentation](https://img.shields.io/badge/docs-{label}-blue.svg?style=flat-square)]({docs_url})"
        )
        if _is_website_demo_enabled(repo_root):
            badges.append(
                f"[![Live Demo](https://img.shields.io/badge/demo-Live_Playground-10b981.svg?style=flat-square)]({docs_url.rstrip('/')}/demo/)"
            )
    return badges


def _detect_docs_links(repo_root: Path, docs_url: str) -> list[tuple[str, str]]:
    if not docs_url or docs_url.rstrip("/") == HA_OVERVIEW_URL:
        return []
    base = docs_url.rstrip("/") + "/"
    has_website_yml = (repo_root / ".website.yml").is_file()
    doc_prefix = f"{base}docs/" if has_website_yml else base
    found: dict[str, tuple[str, str]] = {}
    if _is_website_demo_enabled(repo_root) or (repo_root / "docs" / "demo").is_dir():
        found["demo"] = ("🚀 Live Demo", f"{base}demo/")
    docs_dir = repo_root / "docs"
    if docs_dir.is_dir():
        for entry in sorted(docs_dir.iterdir()):
            if not entry.is_file() or entry.suffix.lower() not in (".md", ".mdx"):
                continue
            stem = entry.stem.lower()
            if stem == "index":
                continue
            label = (
                DOC_LABEL_MAP.get(stem)
                or f"📄 {entry.stem.replace('-', ' ').replace('_', ' ').title()}"
            )
            found[stem] = (label, f"{doc_prefix}{stem}/")
    if (repo_root / "CHANGELOG.md").is_file() and "changelog" not in found:
        found["changelog"] = (DOC_LABEL_MAP["changelog"], f"{doc_prefix}changelog/")
    if (repo_root / "SECURITY.md").is_file() and "security" not in found:
        found["security"] = (DOC_LABEL_MAP["security"], f"{doc_prefix}security/")
    ordered = [found.pop(key) for key in PRIORITY_DOC_KEYS if key in found]
    ordered.extend(found[key] for key in sorted(found))
    return ordered


def _build_quick_links(
    repo_slug: str,
    repo_type: str,
    docs_url: str,
    has_support: bool,
    doc_links: list[tuple[str, str]],
) -> str:
    faq_url = next((u for lbl, u in doc_links if "FAQ" in lbl), "")
    links = [
        f"[📖 Docs]({docs_url})"
        if docs_url
        else f"[📖 Repository](https://github.com/{repo_slug})",
        "[✨ Features](#-features)",
        "[📦 Installation](#-installation)",
        f"[❓ FAQ]({faq_url})"
        if faq_url
        else f"[🐛 Issues](https://github.com/{repo_slug}/issues)",
        f"[🏠 All HA Projects]({HA_OVERVIEW_URL})"
        if repo_type in ("ha-integration", "ha-addon")
        else "[🛡️ Security](SECURITY.md)",
        "[🤝 Contributing](#-contributing)",
        "[❤️ Support](#-support-this-project)"
        if has_support
        else f"[💬 Discussions](https://github.com/{repo_slug}/discussions)",
        "[📄 License](#-license)",
    ]
    return "## 🧭 Quick Links\n\n" + " · ".join(links)


def _build_docs_callout(docs_url: str, doc_links: list[tuple[str, str]]) -> str:
    if not docs_url or docs_url.rstrip("/") == HA_OVERVIEW_URL:
        return ""
    lines = [
        "<!-- readme:docs-start -->",
        "## 📖 Website, Live Demo & Documentation",
        "",
        f"> Explore the website & interactive documentation at **[{docs_url}]({docs_url})** — featuring full-text search, dark/light mode, configuration guides, and FAQ.",
    ]
    if doc_links:
        lines.extend(["", " · ".join(f"[{lbl}]({url})" for lbl, url in doc_links[:8])])
    lines.append("<!-- readme:docs-end -->")
    return "\n".join(lines)


def _build_installation(
    repo_slug: str,
    repo_name: str,
    repo_type: str,
    domain: str,
    readme_cfg: dict[str, Any],
) -> str:
    if readme_cfg.get("install_section") is False:
        return ""
    custom_install = str(readme_cfg.get("custom_install_markdown") or "").strip()
    if custom_install:
        return f"<!-- readme:install-start -->\n{custom_install}\n<!-- readme:install-end -->"
    ha_note = (
        f"\n> 💡 **Browse all FaserF Home Assistant integrations & add-ons:** [{HA_OVERVIEW_URL}]({HA_OVERVIEW_URL})\n"
        if repo_type in ("ha-integration", "ha-addon")
        else ""
    )
    if repo_type == "ha-integration":
        body = (
            "<!-- ha-marketplace:exclude-start -->\n## 📦 Installation\n\n"
            "### Home Assistant Marketplace (fka HACS) (Recommended)\n\n"
            "1. Open **Home Assistant Marketplace** (or **HACS**) in Home Assistant.\n"
            f"2. Search for **{repo_name}** (or add `https://github.com/{repo_slug}` as a custom repository).\n"
            "3. Download the integration and restart Home Assistant.\n"
            f"4. Add the integration via **Settings → Devices & Services → Add Integration** (`{domain or repo_name}`).\n"
            f"{ha_note}\n<!-- ha-marketplace:exclude-end -->"
        )
    elif repo_type == "ha-addon":
        encoded = repo_slug.replace("/", "%2F")
        body = (
            "## 📦 Installation\n\n### Stable Channel (Recommended)\n\n"
            f"[![Add Stable Repository](https://my.home-assistant.io/badges/supervisor_add_addon_repository.svg)](https://my.home-assistant.io/redirect/supervisor_add_addon_repository/?repository_url=https%3A%2F%2Fgithub.com%2F{encoded})\n\n"
            f"Or add `https://github.com/{repo_slug}` under **Settings → Apps → App Store → ⋮ → Repositories**.\n\n"
            f"### Edge Channel (Beta / Dev)\n\nAdd `https://github.com/{repo_slug}#edge` for pre-release builds.\n{ha_note}"
        )
    elif repo_type == "jellyfin-plugin":
        body = (
            "## 📦 Installation\n\n1. Open your **Jellyfin Dashboard → Plugins → Repositories**.\n"
            f"2. Add the plugin repository or download the latest release from [GitHub Releases](https://github.com/{repo_slug}/releases).\n"
            "3. Install the plugin from the catalog and restart Jellyfin."
        )
    elif repo_type == "python":
        body = f"## 📦 Installation\n\n```bash\ngit clone https://github.com/{repo_slug}.git\ncd {repo_name}\npip install -e .\n```"
    elif repo_type == "go":
        body = (
            f"## 📦 Installation\n\nDownload a pre-built binary from [GitHub Releases](https://github.com/{repo_slug}/releases) or build from source:\n\n"
            f"```bash\ngit clone https://github.com/{repo_slug}.git\ncd {repo_name}\ngo build ./...\n```"
        )
    elif repo_type in ("flutter", "android"):
        body = f"## 📦 Installation\n\nDownload the latest release APK/build from [GitHub Releases](https://github.com/{repo_slug}/releases)."
    elif repo_type == "web-extension":
        body = (
            f"## 📦 Installation\n\nDownload the latest extension archive from [GitHub Releases](https://github.com/{repo_slug}/releases) "
            "and load it as an unpacked extension in your browser's extensions page."
        )
    elif repo_type == "docker-stack":
        body = f"## 📦 Installation\n\n```bash\ngit clone https://github.com/{repo_slug}.git\ncd {repo_name}\ndocker compose up -d\n```"
    elif repo_type == "astro":
        body = f"## 📦 Installation\n\n```bash\ngit clone https://github.com/{repo_slug}.git\ncd {repo_name}\nnpm ci\nnpm run build\n```"
    else:
        body = f"## 📦 Installation\n\n```bash\ngit clone https://github.com/{repo_slug}.git\ncd {repo_name}\n```"
    return f"<!-- readme:install-start -->\n{body}\n<!-- readme:install-end -->"


def _resolve_sponsors(
    cfg: dict[str, Any], readme_cfg: dict[str, Any], owner: str
) -> dict[str, Any]:
    raw_sponsors = cfg.get("sponsors")
    raw: dict[str, Any] = raw_sponsors if isinstance(raw_sponsors, dict) else {}
    is_faserf = owner.lower() == "faserf"
    default_on = is_faserf and (
        bool(readme_cfg.get("show_support", True))
        if "show_support" in readme_cfg
        else True
    )
    enabled = (
        False
        if readme_cfg.get("show_support") is False
        else bool(raw.get("enabled", default_on))
    )
    return {
        "enabled": enabled,
        "github": str(
            raw.get("github")
            or readme_cfg.get("sponsor_github")
            or ("FaserF" if is_faserf else "")
        ),
        "paypal": str(
            raw.get("paypal")
            or readme_cfg.get("sponsor_paypal")
            or ("FaserF" if is_faserf else "")
        ),
        "kofi": str(raw.get("kofi") or readme_cfg.get("sponsor_kofi") or ""),
        "sponsor_url": str(raw.get("url") or (SPONSOR_PAGE_URL if is_faserf else "")),
        "custom_markdown": str(raw.get("custom_markdown") or ""),
    }


def _build_support_section(sp: dict[str, Any]) -> str:
    if sp.get("custom_markdown"):
        return f"<!-- readme:support-start -->\n{sp['custom_markdown'].strip()}\n<!-- readme:support-end -->"
    badges: list[str] = []
    if sp.get("github"):
        badges.append(
            f"[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on-GitHub-%23EA4AAA?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/{sp['github']})"
        )
    if sp.get("paypal"):
        badges.append(
            f"[![PayPal](https://img.shields.io/badge/Donate%20via-PayPal-%2300457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/{sp['paypal']})"
        )
    if sp.get("kofi"):
        badges.append(
            f"[![Ko-fi](https://img.shields.io/badge/Support%20on-Ko--fi-%23FF5E5B?style=for-the-badge&logo=ko-fi&logoColor=white)](https://ko-fi.com/{sp['kofi']})"
        )
    if not badges:
        return ""
    extra = (
        f"\n\nMore sponsorship options: [{sp['sponsor_url']}]({sp['sponsor_url']})"
        if sp.get("sponsor_url")
        else ""
    )
    return (
        "<!-- readme:support-start -->\n## ❤️ Support This Project\n\n"
        "> I maintain this project in my **free time** — bug hunting, new features, and testing on real hardware. "
        "Every donation helps keep open-source projects independent and 100% free.\n\n"
        '<div align="center">\n\n'
        + "&nbsp;&nbsp;\n".join(badges)
        + "\n\n</div>"
        + extra
        + "\n<!-- readme:support-end -->"
    )


def _detect_repo_slug(
    repo_root: Path, repo_name: str, readme_cfg: dict[str, Any]
) -> str:
    if readme_cfg.get("repo_slug"):
        return str(readme_cfg["repo_slug"])
    try:
        res = subprocess.run(
            ["git", "-C", str(repo_root), "remote", "get-url", "origin"],
            capture_output=True,
            text=True,
            timeout=3,
            check=False,
        )
        m = re.search(
            r"github\.com[:/]([^/\s]+/[^/\s]+?)(?:\.git)?/?$",
            (res.stdout or "").strip(),
        )
        if m:
            return m.group(1)
    except (OSError, subprocess.SubprocessError):
        pass
    explicit_owner = str(readme_cfg.get("owner") or "").strip()
    explicit_repo = str(readme_cfg.get("repo_name") or "").strip()
    if explicit_owner:
        return f"{explicit_owner}/{explicit_repo or repo_name}"
    env_repo = os.environ.get("GITHUB_REPOSITORY", "").strip()
    if env_repo and "/" in env_repo:
        env_name = env_repo.split("/", 1)[1]
        if not (
            env_name == "repo-template" and repo_name not in ("repo-template", "repo")
        ):
            return env_repo
    owner = str(os.environ.get("GITHUB_REPOSITORY_OWNER") or "FaserF")
    safe_name = (
        explicit_repo
        or ("" if repo_name == "repo" else repo_name)
        or repo_root.resolve().name
    )
    return f"{owner}/{safe_name}"


def reconcile_readme_config(
    repo_root: Path,
    repo_full_name: str,
    repo_type: str,
    data: dict[str, Any],
    *,
    repo_meta: dict[str, Any] | None = None,
) -> list[str]:
    """Centralized README option policy: align repo-config.yml with live repo state.

    Returns a list of human-readable change notes (empty when already aligned).
    """
    del repo_root, repo_type
    notes: list[str] = []
    meta = repo_meta if isinstance(repo_meta, dict) else {}

    readme_cfg = data.get("readme")
    if not isinstance(readme_cfg, dict):
        readme_cfg = {}
        data["readme"] = readme_cfg

    owner, repo_name = (
        repo_full_name.split("/", 1)
        if "/" in repo_full_name
        else ("FaserF", repo_full_name)
    )
    if readme_cfg.get("owner") != owner:
        readme_cfg["owner"] = owner
        notes.append(f"set readme.owner={owner}")
    if readme_cfg.get("repo_name") != repo_name:
        readme_cfg["repo_name"] = repo_name
        notes.append(f"set readme.repo_name={repo_name}")

    # Reconcile visibility when live metadata is provided
    if "isPrivate" in meta and isinstance(meta["isPrivate"], bool):
        is_private = meta["isPrivate"]
        if is_private and data.get("private") is not True:
            data["private"] = True
            notes.append("marked repository private=true")
        elif not is_private and data.get("private") is True:
            data.pop("private", None)
            notes.append("cleared private flag (repo is now public)")
        if "private" in readme_cfg:
            readme_cfg.pop("private", None)
            notes.append("moved private flag to top-level config")
    else:
        is_private = _is_private_repo(data, readme_cfg)

    # Reconcile release existence when live metadata is provided
    if "latestRelease" in meta:
        has_releases = meta["latestRelease"] is not None
        if not has_releases and readme_cfg.get("has_releases") is not False:
            readme_cfg["has_releases"] = False
            notes.append("set readme.has_releases=false (no releases published)")
        elif has_releases and readme_cfg.get("has_releases") is False:
            readme_cfg["has_releases"] = True
            notes.append("set readme.has_releases=true (release detected)")

    # Retire bogus docs_url pointing to the Hermes GitHub App
    raw_docs_url = str(readme_cfg.get("docs_url") or "").strip()
    if raw_docs_url and not sanitize_docs_url(raw_docs_url):
        readme_cfg.pop("docs_url", None)
        notes.append("removed non-documentation readme.docs_url")

    # Retire capsule-render banner mode centrally
    banner_cfg = readme_cfg.get("banner")
    if isinstance(banner_cfg, dict) and str(banner_cfg.get("mode") or "").lower() == "capsule":
        desired_mode = "none" if is_private else "github"
        banner_cfg["mode"] = desired_mode
        notes.append(f"upgraded readme.banner.mode capsule -> {desired_mode}")
    elif is_private and isinstance(banner_cfg, dict) and str(banner_cfg.get("mode") or "").lower() == "github":
        banner_cfg["mode"] = "none"
        notes.append("set readme.banner.mode=none for private repo")
    elif not is_private and banner_cfg is None:
        readme_cfg["banner"] = {"mode": "github"}
        notes.append("set default readme.banner.mode=github")

    return notes

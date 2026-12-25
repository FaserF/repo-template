<!-- readme:header-start -->
<!-- ha-marketplace:exclude-start -->
<p align="center">
  <img src="https://opengraph.githubassets.com/1/FaserF/repo-template" alt="FaserF Repo Template Banner" width="100%">
</p>
<!-- ha-marketplace:exclude-end -->

# FaserF Repo Template

<!-- ha-marketplace:exclude-start -->
[![CI](https://img.shields.io/github/actions/workflow/status/FaserF/repo-template/ci.yml?label=CI&style=flat-square)](https://github.com/FaserF/repo-template/actions/workflows/ci.yml)
[![GitHub Release](https://img.shields.io/github/v/release/FaserF/repo-template?style=flat-square)](https://github.com/FaserF/repo-template/releases)
[![License](https://img.shields.io/github/license/FaserF/repo-template.svg?style=flat-square)](LICENSE)
[![Documentation](https://img.shields.io/badge/docs-Astro_7_Flagship-blue.svg?style=flat-square)](https://faserf.github.io/repo-template/)
[![Live Demo](https://img.shields.io/badge/demo-Live_Playground-10b981.svg?style=flat-square)](https://faserf.github.io/repo-template/demo/)
<!-- ha-marketplace:exclude-end -->

v11 Fleet Standard: Reusable GitHub Actions, @faserf/* v11 UI Kits, Astro 7 Flagship Website Engine, Live Playground, and Multi-Language SDKs.

## 🧭 Quick Links

[📖 Docs](https://faserf.github.io/repo-template/) · [✨ Features](#-features) · [📦 Installation](#-installation) · [🐛 Issues](https://github.com/FaserF/repo-template/issues) · [🛡️ Security](SECURITY.md) · [🤝 Contributing](#-contributing) · [❤️ Support](#-support-this-project) · [📄 License](#-license)
<!-- readme:header-end -->

<!-- readme:docs-start -->
## 📖 Website, Live Demo & Documentation

> Explore the website & interactive documentation at **[https://faserf.github.io/repo-template/](https://faserf.github.io/repo-template/)** — featuring full-text search, dark/light mode, configuration guides, and FAQ.

[🚀 Live Demo](https://faserf.github.io/repo-template/demo/) · [⚙️ Configuration](https://faserf.github.io/repo-template/docs/configuration/) · [📋 Changelog](https://faserf.github.io/repo-template/docs/changelog/) · [🛡️ Security](https://faserf.github.io/repo-template/docs/security/) · [📄 Android Packages](https://faserf.github.io/repo-template/docs/android_packages/) · [📄 Api Resilience](https://faserf.github.io/repo-template/docs/api-resilience/) · [📄 App Control](https://faserf.github.io/repo-template/docs/app-control/) · [📄 Ci Workflows](https://faserf.github.io/repo-template/docs/ci_workflows/)
<!-- readme:docs-end -->

<!-- readme:custom-start -->
## 📸 Live Flagship Site & Interactive Playground

<p align="center">
  <a href="https://faserf.github.io/repo-template/demo/">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="docs/assets/screenshots/playground-dark.webp">
      <source media="(prefers-color-scheme: light)" srcset="docs/assets/screenshots/playground-light.webp">
      <img alt="FaserF Repo Template v11 Interactive Playground preview" src="docs/assets/screenshots/playground-dark.webp" width="100%">
    </picture>
  </a>
</p>

> Explore the live **[Design System v11 Studio, HA Panel & Ingress Sandbox, and Fleet Config Generator](https://faserf.github.io/repo-template/demo/)** — zero backend, Light/Dark/OLED, 6 eco & 6 brand presets, and instant YAML export.

## 🏗️ Ecosystem Architecture

```mermaid
flowchart LR
    T["FaserF/repo-template v11"] --> W["Reusable CI/CD (@v11)<br/>44 Reusable · 72 Total"]
    T --> U["@faserf/* v11 UI Kits<br/>9 Lockstep Packages"]
    T --> S["Web & Docs Engines<br/>Astro 7 · Starlight · Mermaid v13"]
    T --> L["Multi-Language SDKs<br/>Python · Android/Desktop · Go · .NET 10"]
    W & U & S & L --> F["Fleet Repositories<br/>Renovate Train · Drift Guard · AI Ops"]
```

## 📦 Package & SDK Matrix

| Suite | Highlights | Runtime / Stack | Guide |
| :--- | :--- | :--- | :--- |
| **`@faserf/*` v11 (9 packages)** | `tokens`, `ui-core`, `ha-ui`, `addon-ui`, `astro-ui`, `jellyfin-ui`, `pwa-core`, `toolchain`, `update-client` | Node 24/26 · Astro 7 · React 19 · Lit 3 · Tailwind v4 | [Frontend UI Kits](docs/FRONTEND_UI.md) |
| **Python SDKs (5 packages) + Plugin** | `faserf-addon-sdk`, `faserf-ha-templates`, `faserf-ai-core`, `faserf-update-core`, `faserf-ctl` + unified `faserf-agy-suite` | Python 3.14 / 3.15 | [Python & Go SDKs](docs/PYTHON_AND_GO_SDKS.md) |
| **Android Suite (34) + Desktop (2)** | `:design-tokens`, `:network-core`, `:ai-transport-core`, `:compose-designsystem`, `:ecosystem-core`, `:pixel-ai-core`, `:updater-*`, `:desktop-shell-core`, `:desktop-windows-core` | Kotlin 2.4.21 · AGP 9.5.3 · Compose · Maven | [Android Packages](docs/ANDROID_PACKAGES.md) |
| **Go & .NET Libraries** | `go/updatecheck`, `FaserF.Jellyfin.Common` (+ tests) | Go 1.25–1.27 · .NET 10 | [Python & Go SDKs](docs/PYTHON_AND_GO_SDKS.md) |
| **Web & Docs Engines** | Flagship `website-template` (`.website.yml`) & Starlight `pages-template` (`.pages.yml`) | Astro 7 · Mermaid v13 · Pagefind | [Website & Pages](docs/WEBSITE_AND_PAGES.md) |

## ⚙️ Reusable Workflow Suites

| Category | Workflows | Key Capabilities |
| :--- | :--- | :--- |
| **CI & Quality** | `reusable-ci.yml`, `reusable-ci-core.yml`, `reusable-linter.yml` | 3-tier matrix (`short` / `normal` / `full`), Ruff, ESLint, MyPy, `<= 500`-line & UTF-8 guards |
| **Security & Policy** | `reusable-codeql.yml`, `reusable-security-scanner.yml`, `reusable-deprecated-guard.yml` | CodeQL, Bandit, Gitleaks, private-data & drift guards |
| **Release & Publish** | `reusable-release.yml`, `reusable-dev-bump.yml`, `reusable-android-maven-publish.yml` | Semantic releases, SHA-256 notes, wheels & Maven publishing |
| **Publishing & E2E** | `reusable-website.yml`, `reusable-pages.yml`, `reusable-ui-e2e.yml` | Zero-CDN Astro 7 / Starlight deploy, Playwright Axe & Live Demo E2E |
| **Fleet & AI Ops** | `reusable-hermes-bot.yml`, `reusable-ai-solver.yml`, `reusable-pr-reviewer.yml` | Autonomous PR reviews, issue solving, runner quota control ([Guide](docs/FLEET_AND_AI_GOVERNANCE.md)) |

## ✨ Core Standards (December 2026 · v11)

- **Zero-CDN & Legal Ready**: Self-hosted variable typography, inline SVG icons, Mermaid v13 theme-sync, and German § 5 DDG / § 18 MStV / § 25 TDDDG compliance (`LEGAL_IMPRESSUM_ADDRESS` secret + `noindex` headers).
- **Single-PR Release Train**: Consolidated Renovate sync (`renovate/default.json`) with automated template drift protection ([Renovate Sync](docs/RENOVATE_SYNC.md)).
- **Unified Logging & MCP**: Shared redaction ring buffers ([Logging](docs/logging.md)), zero-dependency MCP Streamable HTTP (`2025-03-26`, [MCP Standard](docs/mcp-server-standard.md)), and conformance-tested updates ([Updates](docs/updates.md)).
- **Antigravity Suite, Model Bridge & Rule Hygiene**: Unified `faserf-agy-suite` plugin (replacing legacy standalone plugins), opt-in OmniRoute custom model bridge SSoT (`shared/model_bridge/models.json.example` + `patch_free_antigravity.mjs` injecting `quotaInfo: { remainingFraction: 1.0 }`), flat `PreInvocation` hook schema in `packages/faserf-agy-suite/hooks.json`, and YAML frontmatter validation/auto-fix (`scripts/validate_rules_frontmatter.py`, [Fleet & AI Governance](docs/FLEET_AND_AI_GOVERNANCE.md)).
<!-- readme:custom-end -->

<!-- readme:install-start -->
## 📦 Installation

```bash
git clone https://github.com/FaserF/repo-template.git
cd repo-template
```
<!-- readme:install-end -->

<!-- readme:support-start -->
## ❤️ Support This Project

> I maintain this project in my **free time** — bug hunting, new features, and testing on real hardware. Every donation helps keep open-source projects independent and 100% free.

<div align="center">

[![GitHub Sponsors](https://img.shields.io/badge/Sponsor%20on-GitHub-%23EA4AAA?style=for-the-badge&logo=github-sponsors&logoColor=white)](https://github.com/sponsors/FaserF)&nbsp;&nbsp;
[![PayPal](https://img.shields.io/badge/Donate%20via-PayPal-%2300457C?style=for-the-badge&logo=paypal&logoColor=white)](https://paypal.me/FaserF)

</div>

More sponsorship options: [https://github.com/sponsors/FaserF](https://github.com/sponsors/FaserF)
<!-- readme:support-end -->

<!-- readme:footer-start -->
## 🤖 Autonomous Agent Commands

Interact with `faserf-hermes-agent[bot]` in issues and pull requests:

- `@faserf-hermes-agent review` — Request an on-demand automated code review.
- `@faserf-hermes-agent resolve` — Request autonomous investigation and bugfix PR generation.
- `@faserf-hermes-agent help` — Display supported commands and capabilities.

## 🤝 Contributing

Contributions, issues, and feature requests are welcome via the [issues page](https://github.com/FaserF/repo-template/issues).

## 📄 License

Distributed under the [MIT License](LICENSE).
<!-- readme:footer-end -->

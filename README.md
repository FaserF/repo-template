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
[![License](https://img.shields.io/github/license/FaserF/repo-template?style=flat-square)](LICENSE)
[![Documentation](https://img.shields.io/badge/docs-Documentation-blue?style=flat-square)](https://faserf.github.io/repo-template/)
[![Live Demo](https://img.shields.io/badge/demo-Live_Demo-10b981?style=flat-square)](https://faserf.github.io/repo-template/demo/)
<!-- ha-marketplace:exclude-end -->

Reusable GitHub Actions workflows, shared UI kits, documentation engines, and multi-language SDKs.

## 🧭 Quick Links

[📖 Docs](https://faserf.github.io/repo-template/) · [✨ Features](#-features) · [📦 Installation](#-installation) · [🐛 Issues](https://github.com/FaserF/repo-template/issues) · [🛡️ Security](SECURITY.md) · [🤝 Contributing](#-contributing) · [❤️ Support](#-support-this-project) · [📄 License](#-license)
<!-- readme:header-end -->

<!-- readme:docs-start -->
## 📖 Website, Live Demo & Documentation

> Explore the documentation at **[https://faserf.github.io/repo-template/](https://faserf.github.io/repo-template/)** — configuration guides, usage examples, and troubleshooting.

[🚀 Live Demo](https://faserf.github.io/repo-template/demo/) · [⚙️ Configuration](https://faserf.github.io/repo-template/docs/configuration/) · [📋 Changelog](https://faserf.github.io/repo-template/docs/changelog/) · [🛡️ Security](https://faserf.github.io/repo-template/docs/security/) · [📄 Android Packages](https://faserf.github.io/repo-template/docs/android_packages/) · [📄 Api Resilience](https://faserf.github.io/repo-template/docs/api-resilience/) · [📄 App Control](https://faserf.github.io/repo-template/docs/app-control/) · [📄 Ci Workflows](https://faserf.github.io/repo-template/docs/ci_workflows/)
<!-- readme:docs-end -->

<!-- readme:custom-start -->
## 📸 Interactive Playground

<p align="center">
  <a href="https://faserf.github.io/repo-template/demo/">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="docs/assets/screenshots/playground-dark.webp">
      <source media="(prefers-color-scheme: light)" srcset="docs/assets/screenshots/playground-light.webp">
      <img alt="FaserF Repo Template interactive playground preview" src="docs/assets/screenshots/playground-dark.webp" width="100%">
    </picture>
  </a>
</p>

> Try the live **[Design System Studio & Config Generator](https://faserf.github.io/repo-template/demo/)** — runs in the browser with light, dark, and OLED themes and instant YAML export.

## 🏗️ Architecture

```mermaid
flowchart LR
    T["FaserF/repo-template"] --> W["Reusable CI/CD Workflows"]
    T --> U["Shared UI Kits (@faserf/*)"]
    T --> S["Docs & Website Engines"]
    T --> L["Multi-Language SDKs"]
    W & U & S & L --> F["Managed Repositories"]
```

## ✨ Features

| Area | Highlights | Guide |
| :--- | :--- | :--- |
| **Reusable CI/CD Workflows** | Matrix CI, linting, documentation & badge checks, security scanning, releases, and Playwright E2E | [CI Workflows](docs/CI_WORKFLOWS.md) |
| **Shared UI Kits** | Design tokens and component libraries for Web, Home Assistant panels, add-ons, and docs sites | [Frontend UI Kits](docs/FRONTEND_UI.md) |
| **Multi-Language SDKs** | Shared Python, Android/Desktop, Go, and .NET libraries and CLI tooling | [Python & Go SDKs](docs/PYTHON_AND_GO_SDKS.md) · [Android Packages](docs/ANDROID_PACKAGES.md) |
| **Website & Docs Engines** | Self-hosted Astro and Starlight templates with search, diagrams, and theme sync | [Website & Pages](docs/WEBSITE_AND_PAGES.md) |
| **Documentation Standard** | Unified README structure, dynamic `flat-square` badges, and automated Markdown quality checks | [Docs Standard](docs/DOCS_STANDARD.md) |
| **Fleet & Dependency Sync** | Automated template sync, drift protection, and consolidated Renovate updates | [Renovate Sync](docs/RENOVATE_SYNC.md) · [Fleet Governance](docs/FLEET_AND_AI_GOVERNANCE.md) |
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
## 🤝 Contributing

Contributions, issues, and feature requests are welcome via the [issues page](https://github.com/FaserF/repo-template/issues).

## 📄 License

Distributed under the [MIT License](LICENSE).
<!-- readme:footer-end -->

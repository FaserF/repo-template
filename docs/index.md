---
title: FaserF Repo Template Documentation
sidebar:
  label: Overview
---

Unified **v10** repository template, modular CI/CD workflow suite, Renovate single-PR release train, DTCG `oklch()` design token system, and cross-platform SDKs for every `@FaserF` project archetype.

> [!NOTE]
> **v10 / December 2026 Fleet Baseline:** Node.js **24/26**, Python **3.14/3.15**, Go **1.25–1.27**, Astro **7.5+**, React **19**, Lit **3**, Tailwind CSS **v4**, Mermaid **v13**, and GitHub Actions **`actions/checkout@v7`**, **`actions/setup-python@v7`**, **`actions/setup-node@v7`**, **`actions/github-script@v9`**, and **`reusable-*@v10`**.

## Ecosystem Architecture

```mermaid
flowchart TB
    RT["FaserF/repo-template (v10 SSoT)"]

    subgraph Core["Shared Contracts & Tokens"]
        TOK["@faserf/tokens v10\n(DTCG oklch JSON)"]
        SPEC["shared/ Specs\n(Logging, Update, Auth, Issue)"]
        REN["renovate/default.json\n(+ jellyfin-plugin.json)"]
    end

    subgraph Web["Web & Docs Engines"]
        WEB["website-template\n(Astro 7.5+ / @faserf/astro-ui)"]
        PGS["pages-template\n(Astro Starlight / Mermaid v13)"]
        UI["UI Kits\n(ui-core, ha-ui, addon-ui, jellyfin-ui, pwa-core)"]
    end

    subgraph SDKs["Language SDKs"]
        PY["Python 3.14/3.15\n(ha-templates, addon-sdk, update-core, ai-core)"]
        GO["Go 1.25-1.27\n(go/updatecheck)"]
        KT["Android / Kotlin\n(android-packages/* Maven)"]
        CS["Jellyfin .NET 10\n(FaserF.Jellyfin.Common)"]
    end

    subgraph Auto["CI/CD & Fleet Governance"]
        CI["reusable-*.yml@v10\n(3-Tier CI, E2E, Release, AI Gates)"]
        SYNC["fleet_template_sync.py\n& Drift Guard"]
    end

    RT --> Core
    Core --> Web
    Core --> SDKs
    Core --> Auto
    Auto -->|"Single-PR Release Train"| Child["Downstream Fleet Repositories"]
    Web --> Child
    SDKs --> Child
```

## Quick Start

1. **Choose an archetype preset** from [Archetype Presets](PRESETS.md) and commit it to `.github/repo-config.yml`.
2. **Add `.github/renovate.json`** extending `github>FaserF/repo-template//renovate/default` (see [Renovate Sync](RENOVATE_SYNC.md)).
3. **Add thin caller workflows** in `.github/workflows/` referencing `FaserF/repo-template/.github/workflows/reusable-*.yml@v11` (see [CI Workflows](CI_WORKFLOWS.md)).
4. **Enable documentation or a product site** with `.pages.yml` (`reusable-pages.yml`) or flagship `.website.yml` (`reusable-website.yml`) — see [Website & Pages](WEBSITE_AND_PAGES.md).
5. **Explore the live UI kits** in the [Interactive Live Playground](https://faserf.github.io/repo-template/demo/).

> [!TIP]
> Never edit template-managed files directly in child repositories. Configure behavior in `.github/repo-config.yml`, keep custom README content between `<!-- readme:custom-start -->` and `<!-- readme:custom-end -->`, and propose global improvements upstream.

## Documentation Hub

### Core Template & CI/CD

| Guide | Summary |
| :--- | :--- |
| [CI Workflows](CI_WORKFLOWS.md) | 3-tier execution matrix (`short` / `normal` / `full`), E2E gates, runner routing, and `<= 500`-line guard |
| [Configuration](CONFIGURATION.md) | Full `.github/repo-config.yml` schema, README markers, and FaserF Ecosystem registration |
| [Archetype Presets](PRESETS.md) | Copy-paste presets for HA integrations, add-ons, Docker, Go/Python, Android, and websites |
| [Renovate Sync](RENOVATE_SYNC.md) | Consolidated `FaserF stack` single-PR release train and automatic panel rebuilds |
| [Template Drift Guard](TEMPLATE_DRIFT.md) | Policy invariants enforced by `scripts/check_template_drift.py` and safe customization paths |
| [FaserF AGY Suite](agy-suite/index.md) | Unified Antigravity SSoT plugin (Memory, Fleet/A2A, OmniRoute Relay & Optimizer, MCPHub, SSH, OIDC, Theme) |

### Frontend, Sites & Design System

| Guide | Summary |
| :--- | :--- |
| [Frontend UI Kits](FRONTEND_UI.md) | All 9 `@faserf/*` `v11.0.0` packages, DTCG `oklch()` token fan-out, themes, and WCAG 2.2 AA |
| [Website & Pages](WEBSITE_AND_PAGES.md) | Flagship `website-template` (`.website.yml`) vs. Starlight `pages-template` (`.pages.yml`) |
| [Live Playground](https://faserf.github.io/repo-template/demo/) | Interactive showcase of themes, OLED, eco/brand presets, density, charts, and 4-state async views |

### SDKs, Protocols & Platform Standards

| Guide | Summary |
| :--- | :--- |
| [Python & Go SDKs](PYTHON_AND_GO_SDKS.md) | `faserf-ha-templates`, `faserf-addon-sdk`, `faserf-update-core`, `faserf-ai-core`, and `go/updatecheck` |
| [Android Packages](ANDROID_PACKAGES.md) | Compose design system, updater modules, and shared Kotlin libraries (`de.faserf`) |
| [App Control & E2E](app-control.md) | Unified `app-control-core`, `faserf-ctl` CLI/runner, and reusable Desktop/Android E2E workflows |
| [Unified Logging](logging.md) | Cross-stack logging contract, secret redaction, ring buffer, and frontend → HA bridge |
| [MCP Server Standard](mcp-server-standard.md) | Opt-in stateless Streamable HTTP MCP core (`2025-03-26`) for add-ons and integrations |
| [Unified Update Platform](updates.md) | Zero-token GitHub Releases update engine, SHA-256 verification, and atomic rollback |
| [Fleet & AI Governance](FLEET_AND_AI_GOVERNANCE.md) | AI solver/critic gates, leasing, fleet sweep, line limits, and bot identity guardrails |
| [Prompt Playbooks](PROMPT_PLAYBOOKS.md) | Centralized `v10` `/grill-me` playbooks, `.agents/skills/prompt-playbooks`, and `scripts/run_prompt.py` |
| [MCPHub-First SSH](mcphub-first-ssh.md) | Unified SSH routing guide via MCPHub and direct fallback |
| [Stream Hub AI Scoring](recommendations/stream-hub-ai-scoring.md) | Design recommendation for media stream scoring and ranking |
| [Agent Workflow Best Practices](recommendations/AGENT_WORKFLOW_BEST_PRACTICES.md) | Template-First upstreaming (`owner -> main`, `others -> PR`), local `gh` CLI vs. MCPHub MCP routing, and preflight rules |

## Key v10 Highlights

- **Single-Source DTCG Tokens (`@faserf/tokens@10.0.0`)**: One `oklch()` JSON file emits CSS layers, Lit CSS-in-TS, Jetpack Compose Kotlin objects, and Flutter Dart constants.
- **Flagship Product Sites (`website-template`)**: Astro 7.5+ product website with integrated `/docs/`, Pagefind search, bilingual EN/DE support, and legal pages alongside Starlight `pages-template`.
- **Hardened Release Train**: Single Renovate PR groups `@faserf/*`, template workflows, and Python wheels, rebuilding panel bundles automatically on the PR branch.
- **Strict Quality Floors**: Python 3.14/3.15, Node 24/26, Go 1.25–1.27, `<= 500` lines per file, WCAG 2.2 AA E2E verification, and zero unpinned action refs.

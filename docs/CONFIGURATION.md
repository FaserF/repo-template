---
title: Template Configuration Reference
sidebar:
  label: Configuration
---

Complete reference for `.github/repo-config.yml` in downstream repositories. For copy-paste starter files, see [Archetype Presets](PRESETS.md). For dedicated site configs (`.website.yml` and `.pages.yml`), see [Website & Pages](WEBSITE_AND_PAGES.md).

## Full `.github/repo-config.yml` Schema

```yaml
type: ha-integration        # ha-integration | ha-addon | ha-config | docker-stack | docker | python | go | jellyfin-plugin | dotnet | flutter | android | node | astro | web | php | docs | config | generic
profile: full               # full | minimal
deprecated: false
replacement: ""
keep_local_workflows: []    # filenames exempted from template sync & caller-only checks

ha_integration:
  domain: example

frontend:
  enabled: false            # true only for repos with a Web UI
  mode: none                # none | ha-panel (Lit 3) | addon-ui (React 19) | astro | pages | web-spa | jellyfin-ui | flutter

testing:
  short_cmd: ""             # optional command for short tier (draft / docs-only)
  normal_cmd: ""            # optional command for normal tier (PR / push to default branch)
  full_cmd: ""              # optional command for full tier (release / tag / schedule / full-ci)
  api_health_url: ""        # optional health URL verified via scripts/test_api_smoke.py
  e2e_start_cmd: ""         # optional server start command for fullstack Playwright E2E
  e2e_routes: "/"           # comma-separated routes crawled in E2E
  e2e_on_pr: false          # true to run fullstack E2E on normal PRs
  pwa_check: false          # auto-true when vite-plugin-pwa or sw-custom.js is detected
  ux_compliance: true       # run scripts/test_ux_compliance.mjs

ci:
  autofix_pr: false         # opt-in PR-only formatting commits (never pushes directly to main)

manifest:
  enabled: false            # opt-in AST/route manifest via scripts/generate_manifest.py

pages:
  enabled: false            # true to build Starlight docs via pages-template (.pages.yml)
  site_url: ""              # optional custom URL override

sponsors:
  enabled: false            # default false for 3rd-party repos; auto-true for FaserF
  github: ""
  paypal: ""
  kofi: ""
  custom_markdown: ""

readme:
  managed: true             # false disables standardized README rendering
  title: ""
  tagline: ""
  logo: ""
  docs_url: ""
  quick_links: true
  show_agent_commands: false
  custom_sections_file: ".github/readme-sections.md"

issue_templates:
  enabled: true

renovate:
  enabled: true
```

> [!NOTE]
> **Website vs. Pages Config:** `.github/repo-config.yml` controls CI, README, Renovate, and basic `pages` metadata. Full **Starlight** docs customization lives in `.pages.yml` (`pages-template/schema/pages.schema.json`), and flagship **Astro 7.5+ product sites** live in `.website.yml` (`website-template/schema/website.schema.json`). See [Website & Pages](WEBSITE_AND_PAGES.md).

## Key Field Reference

| Section | Field | Purpose |
| :--- | :--- | :--- |
| Root | `type` | Primary archetype hint used by `scripts/ci_matrix_detect.py` |
| Root | `keep_local_workflows` | Protects repo-specific `.github/workflows/*.yml` files from [Template Drift Guard](TEMPLATE_DRIFT.md) |
| `frontend` | `mode` | Selects `ha-panel` (Lit 3), `addon-ui` (React 19 + Tailwind v4), `astro` (Astro 7.5+), `pages`, `jellyfin-ui`, `web-spa`, or `flutter` |
| `testing` | `short_cmd` / `normal_cmd` / `full_cmd` | Overrides default test commands per CI tier without modifying caller workflows |
| `testing` | `ux_compliance` | Enforces WCAG 2.2 AA, tap targets, and responsive rules via `scripts/test_ux_compliance.mjs` |
| `readme` | `managed` | Enables `scripts/render_readme.py` auto-managed sections while protecting custom blocks |
| `renovate` | `enabled` | When `true`, drift guard requires `.github/renovate.json` extending `renovate/default` |

## Foolproof README Section Markers

`scripts/render_readme.py` only updates auto-managed blocks (`header`, `install`, `support`, `footer`). Everything between these markers belongs strictly to your repository:

```markdown
<!-- readme:custom-start -->
Your project-specific features, examples, and screenshots stay untouched.
<!-- readme:custom-end -->
```

Legacy READMEs without markers are safely wrapped on first sync.

> [!TIP]
> For Home Assistant Marketplace parity, wrap GitHub-only badges and install blocks in `<!-- ha-marketplace:exclude-start -->` / `<!-- ha-marketplace:exclude-end -->`.

## FaserF Ecosystem (`ecosystem`)

Integrations built on `faserf-ha-templates` can opt into **HA Sentinel** monitoring and mutual **Peer Capability Discovery**:

```yaml
ecosystem:
  sentinel: true        # Register anonymously with ha_sentinel if installed
  peer_discovery: true  # Publish capabilities on hass.data["faserf_ecosystem"]
```

Use `async_register_faserf_integration(...)` and `get_ecosystem_peers(hass, capability=...)` from `faserf_ha_templates.ecosystem`. See [Python & Go SDKs](PYTHON_AND_GO_SDKS.md) for API details.

## Related Guides

- [Archetype Presets](PRESETS.md) — ready-to-copy configs
- [CI Workflows](CI_WORKFLOWS.md) — how `.github/repo-config.yml` drives matrix detection
- [Frontend UI Kits](FRONTEND_UI.md) — `@faserf/*` `v10.0.0` packages and themes
- [Website & Pages](WEBSITE_AND_PAGES.md) — `.website.yml` and `.pages.yml` schemas
- [Renovate Sync](RENOVATE_SYNC.md) — single-PR release train setup
- [Template Drift Guard](TEMPLATE_DRIFT.md) — policy enforcement and line-limit exemptions

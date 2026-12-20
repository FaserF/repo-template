# Template Configuration Reference (`.github/repo-config.yml`)

Complete reference for all configuration keys in `.github/repo-config.yml`. For copy-paste examples, see [Archetype Presets](PRESETS.md).

## Full Schema

```yaml
type: ha-integration        # ha-integration | ha-addon | docker-stack | python | go | jellyfin-plugin | flutter | node | php | docs | config | generic
profile: full               # full | minimal
deprecated: false
replacement: ""

ha_integration:
  domain: example

frontend:
  enabled: false            # true only for repos with a Web UI
  mode: none                # none | ha-panel (Lit 3) | addon-ui (React 19) | astro | pages | web-spa | flutter

testing:
  short_cmd: ""             # optional custom command for short tier (draft/docs-only)
  normal_cmd: ""            # optional custom command for normal tier (PR/push to main)
  full_cmd: ""              # optional custom command for full tier (release/tag/schedule/full-ci label)
  api_health_url: ""        # optional health URL verified via scripts/test_api_smoke.py
  e2e_start_cmd: ""         # optional server start command for fullstack Playwright E2E
  e2e_routes: "/"           # comma-separated routes crawled in E2E
  e2e_on_pr: false          # set true to run fullstack E2E on normal PRs
  pwa_check: false          # auto-true when vite-plugin-pwa or sw-custom.js is detected
  ux_compliance: true       # run scripts/test_ux_compliance.mjs

ci:
  autofix_pr: false         # opt-in PR-only formatting commits (never pushes directly to main)

manifest:
  enabled: false            # opt-in AST/route manifest via scripts/generate_manifest.py

pages:
  enabled: false            # true to build Glassmorphic GitHub Pages from docs/*.md
  site_url: ""              # optional custom URL override

sponsors:
  enabled: false            # default false for 3rd-party devs; auto-true for owner == FaserF
  github: ""
  paypal: ""
  kofi: ""
  custom_markdown: ""

readme:
  managed: true             # set false to disable standardized README rendering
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

## Foolproof README Section Markers

`scripts/render_readme.py` only overwrites auto-managed blocks (`header`, `install`, `support`, `footer`). Everything inside `<!-- readme:custom-start -->` and `<!-- readme:custom-end -->` belongs strictly to your project. Legacy READMEs without markers are automatically wrapped safely on first sync.

## Related Guides

- [Archetype Presets](PRESETS.md)
- [Frontend UI Kits](FRONTEND_UI.md)
- [Renovate Single-PR Sync](RENOVATE_SYNC.md)
- [Modular CI Workflows](CI_WORKFLOWS.md)

## FaserF Ecosystem (`ecosystem`)

Integrations built on `faserf-ha-templates` v2.5.0+ can opt in to native **HA Sentinel** monitoring and mutual **Peer Capability Discovery**:

```yaml
ecosystem:
  sentinel: true        # Register anonymously with ha_sentinel if installed
  peer_discovery: true  # Publish capabilities on hass.data["faserf_ecosystem"]
```

Use `async_register_faserf_integration(...)` and `get_ecosystem_peers(hass, capability=...)` from `faserf_ha_templates.ecosystem`.


# Template Configuration Reference (`.github/hermes-repo.yml`)

Complete reference for all configuration keys in `.github/hermes-repo.yml`. For copy-paste examples, see [Archetype Presets](PRESETS.md).

## Full Schema

```yaml
type: ha-integration        # ha-integration | ha-addon | python | go | node | android | generic
profile: full               # full | minimal
deprecated: false
replacement: ""

ha_integration:
  domain: example

frontend:
  enabled: false            # true only for repos with a Web UI
  mode: none                # none | ha-panel (Lit 3) | addon-ui (React 19)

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

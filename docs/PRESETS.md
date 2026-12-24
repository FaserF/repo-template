---
title: Repository Archetype Presets
sidebar:
  label: Archetype Presets
---

Copy the preset matching your repository into `.github/repo-config.yml`. Full schema details live in [Configuration](CONFIGURATION.md).

## 1. Home Assistant Custom Integration (with Embedded Panel)

For integrations with a Lit 3 embedded panel (`@faserf/ha-ui` `^10.0.0`):

```yaml
type: ha-integration
profile: full
ha_integration:
  domain: my_integration
frontend:
  enabled: true
  mode: ha-panel
readme:
  managed: true
  title: "My Integration (for Home Assistant)"
  tagline: "Local, async Home Assistant integration."
  quick_links: true
pages:
  enabled: true
ecosystem:
  sentinel: true
  peer_discovery: true
sponsors:
  enabled: false # set true with github/paypal/kofi to enable FUNDING.yml + Support block
issue_templates:
  enabled: true
renovate:
  enabled: true
```

## 2. Home Assistant App / Add-on (with Ingress Web UI)

For Supervisor add-ons using React 19 + Tailwind v4 (`@faserf/addon-ui` `^10.0.0`):

```yaml
type: ha-addon
profile: full
frontend:
  enabled: true
  mode: addon-ui
readme:
  managed: true
  title: "My Home Assistant Apps"
  tagline: "Curated Home Assistant Apps with responsive Ingress UI."
pages:
  enabled: true
renovate:
  enabled: true
```

## 3. Flagship Product Website + Integrated Docs (`website-template`)

For public products using Astro 7.5+ + `@faserf/astro-ui` `^10.0.0` (add `.website.yml` and call `reusable-website.yml@v10` — see [Website & Pages](WEBSITE_AND_PAGES.md)):

```yaml
type: astro
profile: full
frontend:
  enabled: true
  mode: astro
readme:
  managed: true
  title: "My Product"
  tagline: "Flagship product site with integrated /docs/ and Pagefind search."
  quick_links: true
pages:
  enabled: false # deployed via .website.yml + reusable-website.yml@v10
renovate:
  enabled: true
```

## 4. Standalone Service / Docker App (Go 1.25–1.27 or Python 3.14/3.15)

```yaml
type: docker # or go / python
profile: full
frontend:
  enabled: false
testing:
  api_health_url: "http://127.0.0.1:8080/health"
readme:
  managed: true
  title: "My Service"
  tagline: "Lightweight containerized service (python:3.14-alpine or Go 1.25+)."
  quick_links: true
pages:
  enabled: true
issue_templates:
  enabled: true
renovate:
  enabled: true
```

## 5. Lightweight Python / Go / Node Library

```yaml
type: python # or go / node
profile: minimal
readme:
  managed: true
  quick_links: false
issue_templates:
  enabled: true
renovate:
  enabled: true
```

## 6. Android App / Shared Kotlin Library

For Compose apps consuming `android-packages/` (`de.faserf` Maven AARs — see [Android Packages](ANDROID_PACKAGES.md)):

```yaml
type: android
profile: full
readme:
  managed: true
pages:
  enabled: false
issue_templates:
  enabled: true
renovate:
  enabled: true
```

## 7. Jellyfin Plugin (`.NET 10`)

Extend both `renovate/default` and `renovate/jellyfin-plugin` in `.github/renovate.json` to keep EF Core and Npgsql aligned with Jellyfin's host runtime ABI:

```yaml
type: jellyfin-plugin
profile: full
frontend:
  enabled: false
readme:
  managed: true
  title: "My Jellyfin Plugin"
  tagline: "Jellyfin plugin built on FaserF.Jellyfin.Common."
pages:
  enabled: true
renovate:
  enabled: true
```

> [!TIP]
> For interactive demos and component previews before choosing a UI mode (`ha-panel`, `addon-ui`, `astro`, `jellyfin-ui`), visit the [Live Playground](https://faserf.github.io/repo-template/demo/).

---

> [!NOTE]
> Use [Template Drift Guard](TEMPLATE_DRIFT.md) (`keep_local_workflows: [...]`) whenever a repository requires bespoke workflows outside the reusable `@v10` catalog.

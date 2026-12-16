# Repository Archetype Presets (`.github/repo-config.yml`)

Copy the preset matching your repository into `.github/repo-config.yml`. All fields are documented in [Configuration](CONFIGURATION.md).

## 1. Home Assistant Custom Integration (with Embedded Panel)

Ideal for integrations like `ha-finance-hub`, `ha-googlehome`, `ha-agy-headless`, or `ha-openwrt`:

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
sponsors:
  enabled: false # set true and add github/paypal/kofi to enable FUNDING.yml + Support block
issue_templates:
  enabled: true
renovate:
  enabled: true
```

## 2. Home Assistant App / Add-on Collection (with Ingress Web UI)

Ideal for Supervisor add-ons like `hassio-addons` (`media-hub`, `whatsapp`, `traderepublic`):

```yaml
type: ha-addon
profile: full
frontend:
  enabled: true
  mode: addon-ui
readme:
  managed: true
  title: "My Home Assistant Apps"
  tagline: "Curated Home Assistant Apps with Glassmorphic Ingress UI."
pages:
  enabled: true
releases:
  post_dev_bump: false
  auto_beta: false
```

## 3. Standalone Service / Docker App (e.g. ShieldDNS)

Ideal for self-hosted Go/Python/Docker services with dashboards, MFA, and APIs:

```yaml
type: go # or python / generic
profile: full
frontend:
  enabled: false
readme:
  managed: true
  title: "ShieldDNS"
  tagline: "High-performance encrypted DNS server (DoT/DoH/DoQ)."
  logo: "admin/www/logo.png"
  quick_links: true
pages:
  enabled: true
```

## 4. Lightweight Python / Go / Node Library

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

## 5. Android Companion App

```yaml
type: android
profile: full
readme:
  managed: true
pages:
  enabled: false
releases:
  enabled: true
  semantic: true
```

## 6. Docker Service / Container App

Ideal for standalone containerized microservices with multi-stage Alpine builds, non-root runtime, and `HEALTHCHECK`:

```yaml
type: docker
profile: full
docker:
  base_image: "python:3.14-alpine"
  port: 8080
  healthcheck_path: "/health"
readme:
  managed: true
  title: "My Docker Service"
  tagline: "Lightweight containerized service."
  quick_links: true
pages:
  enabled: true
issue_templates:
  enabled: true
renovate:
  enabled: true
```

> [!TIP]
> Use the interactive [Repo & Add-on Generator](https://faserf.github.io/repo-template/generator.html) (available to `FaserF` and `Eidolf`) to configure any preset and scaffold new or existing repositories automatically via `faserf-hermes-agent[bot]`.

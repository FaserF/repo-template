# FaserF GitHub Pages Platform (`pages-template`)

Lean, Microsoft-Learn-style documentation engine powered by **Astro Starlight** and **Pagefind**. Downstream repositories require zero Node.js/Astro boilerplate.

## Quick Start (Child Repository)

Create `.github/workflows/pages.yml` in your repository:

```yaml
name: Deploy GitHub Pages

on:
  push:
    branches: [main, master]
    paths:
      - "docs/**"
      - ".pages.yml"
      - "README.md"
      - "CHANGELOG.md"
      - ".github/workflows/pages.yml"
  release:
    types: [published]
  workflow_dispatch:

permissions:
  contents: read
  pages: write
  id-token: write

concurrency:
  group: "pages"
  cancel-in-progress: false

jobs:
  pages:
    uses: FaserF/repo-template/.github/workflows/reusable-pages.yml@main
```

## Configuration Priority Cascade

1. **Workflow Inputs / CLI Flags** (`with:` in `.github/workflows/pages.yml` or `--site-title`, `--repo-type`, etc.)
2. **`.pages.yml`** in the target repository root (validated against `schema/pages.schema.json`)
3. **Auto-Detection** (`custom_components/*/manifest.json`, `hacs.json`, `config.yaml`, `pyproject.toml`, `VERSION`, `README.md`, `icon.png`/`logo.png`, `GITHUB_REPOSITORY`)
4. **Template Defaults**

## `.pages.yml` Reference

All fields are optional; unset values fall back down the cascade:

```yaml
site:
  title: My Integration
  description: Short project description
  custom_domain: docs.example.com
  logo: docs/assets/logo.png

type: auto # auto | ha-integration | ha-addon | python | generic

theme:
  accent_color: "#03a9f4"
  default_mode: dark # dark | light | auto

hero:
  tagline: Concise hero tagline
  badges:
    - type: version
    - type: hacs
  actions:
    - text: Get Started
      link: /installation/
      variant: primary

content:
  docs_dir: docs
  include_root_files:
    changelog: true
    security: true
  exclude:
    - "docs/internal/**"
  sidebar_order:
    - installation
    - configuration
    - changelog
    - security

features:
  search: true
  edit_link: true
  last_updated: true
  github_alerts: true
  mermaid: false
```

## Local Development & Preview

Test against any local repository path:

```bash
cd pages-template
npm ci
node scripts/ingest.mjs --source /path/to/target-repo --out .
npm run build
npm run preview
```

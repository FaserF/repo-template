# Website & Pages Platform

FaserF repositories ship documentation and product websites with zero Node.js boilerplate via two reusable Astro 7 templates:

- **Flagship `website-template`** (`.website.yml` + `reusable-website.yml`) — full product landing page, interactive showcase, integrated `/docs/` portal, Pagefind search, live `/demo/`, and German legal compliance.
- **Lean `pages-template`** (`.pages.yml` + `reusable-pages.yml`) — Microsoft-Learn-style Astro Starlight docs site with automatic repository introspection and Mermaid rendering.

Live interactive showcase: [https://faserf.github.io/repo-template/demo/](https://faserf.github.io/repo-template/demo/)

## Flagship vs. Starlight Comparison

| Capability | `website-template` (Flagship) | `pages-template` (Starlight) |
|---|---|---|
| Config file | `.website.yml` (`website.schema.json`) | `.pages.yml` (`pages.schema.json`) |
| Reusable workflow | `reusable-website.yml` | `reusable-pages.yml` |
| Layout engine | Astro 7 + `@faserf/astro-ui` | Astro 7 + `@astrojs/starlight` |
| Primary use case | Product marketing + integrated `/docs/` + `/demo/` | Pure technical documentation portal |
| Theme & tokens | OKLCH `brand_hue`, Auto / Light / Dark / OLED | Eco accent color, Light / Dark / Auto |
| Bilingual EN/DE | Built-in `i18n.en` / `i18n.de` dictionary | Standard docs content |
| Search | Pagefind v1.4 (`postbuild-search.mjs`) + `docs-search.json` fallback | Built-in Starlight Pagefind search |
| Live `/demo/` | 5 modes via `build-demo.mjs` | Preview workbench (`ha-host.html`, `jellyfin-host.html`) |
| Legal pages | `/impressum` + `/datenschutzerklaerung` (§ 5 DDG, § 18 MStV, § 25 TDDDG) | Minimal footer links |
| Deploy targets | `github-pages`, `cloudflare-pages`, or `both` | GitHub Pages |
| Automated gates | UI contract, UX/PWA compliance, Playwright E2E, live demo E2E | Dist validator (`validate-dist.mjs`) |

## Build & Ingest Pipeline

```mermaid
flowchart LR
  subgraph Sources["Repository Sources"]
    W[".website.yml"]
    D["docs/**/*.md + root extras"]
    M["demo source & fixtures"]
  end

  subgraph Ingest["ingest-website.mjs"]
    V["AJV Schema Validation"]
    DI["ingest-docs-helper.mjs"]
    BD["build-demo.mjs"]
    PWA["generate-pwa.mjs + _headers"]
  end

  subgraph Build["Astro 7 Static Build"]
    A["Astro 7 + @faserf/astro-ui"]
    MR["Mermaid v13 + DocsEnhancements"]
    PF["Pagefind Index (postbuild-search.mjs)"]
  end

  subgraph Gates["Verification Gates"]
    UC["validate_ui_contract.mjs"]
    UX["test_ux_compliance.mjs"]
    E2E["test_ui_e2e.mjs + verify_live_demo_e2e.mjs"]
  end

  subgraph Deploy["Hosting Targets"]
    GHP["GitHub Pages (base=/repo)"]
    CFP["Cloudflare Pages (base=/)"]
  end

  W --> V
  D --> DI
  M --> BD
  V --> A
  DI --> A
  BD --> A
  PWA --> A
  A --> MR --> PF
  PF --> UC --> UX --> E2E
  E2E --> GHP
  E2E --> CFP
```

During dual deploys (`deploy_target: both`), `reusable-website.yml` builds two separate artifacts: `dist-cf` rooted at `/` for Cloudflare Pages and `dist-gh` scoped to `/<repo-name>` for GitHub Pages (unless a `custom_domain` or `<owner>.github.io` repo overrides the base path to `/`).

## Documentation Enhancements

`website-template/src/components/DocsEnhancements.astro` and `pages-template/src/components/Head.astro` provide client-side, zero-CDN enhancements for rendered Markdown:

- **Mermaid v13 theme-sync** — Containers marked `[data-wt-mermaid]` (`pre.mermaid` in `website-template`, or `pre[data-language="mermaid"]` in `pages-template` when `features.mermaid: true`) store raw diagram source in `data-mermaid-src` and re-render with `securityLevel: "strict"`. A `MutationObserver` watches `data-theme`, `class`, `data-faserf-theme`, and `data-faserf-oled` (plus `prefers-color-scheme`) to switch between `dark` and `default` themes live.
- **Copy-to-clipboard code blocks** — Every non-Mermaid `<pre>` block inside `.wt-docs-article` is wrapped in `.wt-code-wrap` with an accessible `.wt-copy-btn` button using `navigator.clipboard.writeText`, displaying transient `Copied!` / `Failed` status states.
- **Accessible tabs (`[data-wt-tabs]` & `[data-faserf-tabs]`)** — Docs tabs bound via `[data-wt-tabs]` support roving `tabindex`, `ArrowLeft`/`ArrowRight`/`Home`/`End` keyboard navigation, and ARIA `aria-selected` sync. Starlight (`pages-template`) implements matching `[data-wt-tabs]` behavior for parity across both engines. Landing-page `InteractiveShowcaseTabs.astro` (`[data-faserf-tabs]`) additionally uses native `focusgroup="tablist nomemory"` and `hidden="until-found"` with `beforematch` so browser find-in-page opens collapsed panels.
- **Pagefind UI (`DocsSearch.astro`)** — Lazy-loads `${basePrefix}/pagefind/pagefind.js` on input (120 ms debounce), renders up to 8 results with live region status announcements, and supports full keyboard navigation (`ArrowDown`/`ArrowUp`/`Enter`/`Escape`).

## Declarative `.website.yml` Extensions & Reusable Components

Flagship sites stay zero-boilerplate by declaring optional landing-page blocks in `.website.yml`:

- **`hero.badges`** — Compact status/version badges rendered beneath the hero subtitle (for example release channel, runtime compatibility, or license tags).
- **`install_tabs`** — Multi-method installation switcher powered by `QuickInstallTabs.astro` (e.g., HACS, Docker, CLI, or package managers) with copy buttons and `[data-wt-tabs]` keyboard navigation.
- **`custom_sections` slots** — Inject repo-specific Astro/HTML sections into fixed layout anchors without forking `website-template`: `before_showcase`, `after_showcase`, `after_bento`, `before_downloads`, and `after_downloads`.

Reusable `@faserf/astro-ui` building blocks complement these slots:

| Component | Purpose |
|---|---|
| `QuickInstallTabs` | Accessible multi-tab install command switcher with one-click copy (`install_tabs`) |
| `HaMockStudio` | Interactive Home Assistant panel & entity mock studio (theme/viewport previews) |
| `ConfigGeneratorStudio` | Interactive YAML/config builder with live validation and instant copy/download |

## Automatic Caller Generation (`fleet_sync`)

`fleet_sync` automatically reconciles the site deployment caller workflow based on repository config:

- **`.website.yml` present or `pages.engine: website`** — Generates a caller referencing `reusable-website.yml@v10` (full flagship landing page + `/docs/` + optional `/demo/`).
- **`.pages.yml` present (default `pages.engine: starlight`)** — Generates a caller referencing `reusable-pages.yml@v10` (lean Starlight docs portal).

## Live `/demo/` Modes

Enable an interactive sandbox under `/demo/` by configuring `demo:` in `.website.yml`. `website-template/scripts/build-demo.mjs` runs optional fixture scripts and build commands, injects `faserf-demo-runtime.js` with `window.__FASERF_DEMO_CONFIG__`, writes `demo-manifest.json`, and generates SPA `_redirects` rules for Cloudflare Pages.

| Mode | Purpose | Behavior in `build-demo.mjs` |
|---|---|---|
| `vite-spa` | Standalone React/Vite SPA demo | Copies `source_dir/dist_subdir`, injects runtime script, and mirrors declared `routes` to `index.html`. |
| `ha-panel` | Home Assistant custom panel preview | Copies `ha-host.html`, `ha-mock-runtime.js`, `demo-data.json`, `preview-meta.json`, and panel bundle into `demo/bundle/`. |
| `multi-device-launcher` / `multi-device-studio` / `real-spa` | Real SPA live demo mounted directly at `/demo/` | Fail-fast builds `web_hub_dir` (or `source_dir`), copies `dist/` directly to `public/demo/`, copies optional `assets_dir` & resized `wallpapers_dir`, and injects `faserf-demo-runtime.js` with `demo_bar: hidden` by default (zero fake JS simulators, zero iframe wrapper). |
| `addons-store` | HA Add-on Store catalog demo | Copies built catalog UI with fixture data and mirrors sub-routes. |
| `custom-dir` | Pre-built static demo directory (default) | Copies `source_dir` (or `source_dir/dist_subdir`) straight into `public/demo/`. |

When `dist/demo/demo-manifest.json` exists, `reusable-website.yml` automatically executes `scripts/verify_live_demo_e2e.mjs` in Playwright to verify interactive selectors and mocked API routes.

## Zero-CDN & German Legal Compliance

Both templates enforce zero external CDNs, zero third-party fonts, and zero tracking cookies:

- **Self-hosted assets** — Inline SVG icons (`Icon.astro`) and bundled variable fonts eliminate external font or script requests, aligning with **§ 25 Abs. 2 Nr. 2 TDDDG**.
- **Imprint (`/impressum`)** — `LegalImprint.astro` outputs bilingual EN/DE notices compliant with **§ 5 DDG** and **§ 18 Abs. 2 MStV**. Pass your postal address exclusively via the `LEGAL_IMPRESSUM_ADDRESS` repository secret; it is Base64-encoded at build time and decoded client-side to deter naive scrapers.
- **Privacy policy (`/datenschutzerklaerung`)** — Driven by `site.legal` (`hosting_provider`: `cloudflare-pages`, `github-pages`, or `both`, `uses_turnstile`, `contact_endpoint`, and `uses_github_api`).
- **Crawler & security headers** — `ingest-website.mjs` emits `public/_headers` setting `X-Robots-Tag: noindex, nofollow, noarchive` on `/impressum*` and `/datenschutzerklaerung*`, alongside `X-Content-Type-Options: nosniff` and `Referrer-Policy: strict-origin-when-cross-origin` on `/*`. Legal pages also render `<meta name="robots" content="noindex, nofollow, noarchive">`.

## Minimal Caller Workflow (`.github/workflows/website.yml`)

```yaml
name: Deploy Website
on:
  push:
    branches: [main]
    paths: [".website.yml", "docs/**", "README.md", ".github/workflows/website.yml"]
  release:
    types: [published]
  workflow_dispatch:

permissions:
  contents: read
  pages: write
  id-token: write

jobs:
  website:
    uses: FaserF/repo-template/.github/workflows/reusable-website.yml@v10
    with:
      deploy_target: github-pages
      config_path: .website.yml
    secrets:
      LEGAL_IMPRESSUM_ADDRESS: ${{ secrets.LEGAL_IMPRESSUM_ADDRESS }}
```

## Related Documentation

- [Configuration Reference](CONFIGURATION.md) — shared repo config files and variables
- [Frontend UI Kits](FRONTEND_UI.md) — `@faserf/astro-ui`, `@faserf/tokens`, and OKLCH themes
- [CI Workflows](CI_WORKFLOWS.md) — reusable workflow matrix, UI contract, and E2E gates

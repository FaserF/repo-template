---
title: Universal Frontend UI Kits (v10.0.0)
sidebar:
  label: Frontend UI Kits
---

Lockstep `@faserf/*` packages (`10.0.0`) built on one W3C DTCG `oklch()` token SSoT (`@faserf/tokens`) and one Lit 3 web component core (`@faserf/ui-core`). Preview every package and theme interactively in the [Live Playground](https://faserf.github.io/repo-template/demo/).

## DTCG `oklch()` Token Fan-Out

`node scripts/generate_tokens.mjs` compiles `frontend-template/shared-tokens/faserf-tokens.json` via `scripts/tokens/{json,css,palette,ts,ha,android}.mjs` into every platform target:

```mermaid
flowchart LR
    SRC["faserf-tokens.json\n(W3C DTCG / oklch SSoT)"] --> GEN["scripts/generate_tokens.mjs\n(+ scripts/tokens/*)"]

    GEN --> CSS["CSS Layers & Themes\nfaserf-tokens.css\nfaserf-themes.css\nfaserf-base.css"]
    GEN --> TS["Lit CSS-in-TS\nfrontend-template/ha-ui/\ntokens.css.ts"]
    GEN --> KT["Jetpack Compose Kotlin\nFaserfColorTokens.kt\nFaserfMotionTokens.kt\nFaserfGlassTokens.kt\nFaserfTvTokens.kt"]
    GEN --> DART["Flutter / Dart\nfrontend-template/shared-tokens/\nfaserf_tokens.dart"]

    CSS --> WEB["@faserf/astro-ui\n@faserf/addon-ui (Tailwind v4)\n@faserf/jellyfin-ui\nwebsite-template / pages-template"]
    TS --> HA["@faserf/ha-ui\n(Lit 3 HA Panels)"]
    KT --> AND["android-packages/\ncompose-designsystem"]
    DART --> FLT["Flutter Apps"]
```

> [!IMPORTANT]
> **Edit Only the Source JSON:** Never hand-edit generated CSS, `.css.ts`, `.kt`, or `.dart` token files. Modify `frontend-template/shared-tokens/faserf-tokens.json`, run `node scripts/generate_tokens.mjs`, and verify with `node scripts/check_css_tokens.mjs --with-kotlin`.

## Packages (9)

| Package (`@faserf/*@10.0.0`) | Stack | Purpose |
| :--- | :--- | :--- |
| `@faserf/tokens` | DTCG JSON / CSS `oklch()` / Kotlin / Dart | Semantic tokens, `light-dark()`, cascade layers (`@layer faserf.tokens`), 3-tier surfaces vs. chrome-only glass, 6 eco + 5 brand presets, self-hosted fonts |
| `@faserf/ui-core` | Lit 3 + ESM bundle | Shared custom elements, 4-state async contract (`resolveAsyncViewState`, `matchAsyncView`, `renderAsyncView`), Fritsch-Carlson cubic helper (`buildSmoothPath`), `fmt*` formatters, `theme.ts` |
| `@faserf/addon-ui` | React 19 + Tailwind v4 | Native `<dialog>` modals, Popover menus, `useAsyncView` + `<AsyncView>`, `@faserf/ui-core` wrappers, single-import `./tailwind.css` |
| `@faserf/ha-ui` | Lit 3 HA Panel | Modular `panel-shell/` & `config-view/`, fintech primitives, `100dvh` + safe-area, re-exported state helpers & formatters (zero SW registration) |
| `@faserf/astro-ui` | Astro 7.5+ | Modular CSS layers, Popover `Navbar` (`<= 640px` bottom dock, `>= 641px` top pill), canonical `BaseLayout`, build-time `GitHubWidget` |
| `@faserf/jellyfin-ui` | Copy-mode CSS/JS | Token-backed dashboard/config kit with solid data cards, accessible focus rings, and `44px` tap targets |
| `@faserf/pwa-core` | Workbox / Vite PWA | Installable manifest preset (`display_override`, maskable icons, `shortcuts`, `screenshots`), offline queue, connectivity supervisor |
| `@faserf/toolchain` | Vite / Vitest / TS / ESLint | Centralized Node 24/26 build, test, lint, and tsconfig presets plus `faserf-check-size` CLI |
| `@faserf/update-client` | TypeScript | Shared update-check client, version/channel helpers, and DOMPurify-sanitized GFM markdown renderer |

## Theme, Eco, Brand & Density Model

- **HTML attributes**:
  - `data-faserf-theme="auto|light|dark"`
  - `data-faserf-oled` (boolean attribute, dark mode only)
  - `data-faserf-eco="app|ha|jellyfin|infra|nexscore|switchcraft"`
  - `data-faserf-brand="indigo-emerald|navy-cyan|fintech|media|infra"`
  - `data-faserf-density="comfortable|compact"`
- **Storage keys**: `faserf-theme` (`auto|light|dark`) and `faserf-oled` (`"1"|"0"`).
- **Chrome-Only Liquid Glass**: `backdrop-filter` blur is strictly reserved for floating navigation chrome, sheets, and dialogs — never on data cards, tables, or KPI tiles. Automatically disabled under `prefers-reduced-motion: reduce` and `.faserf-low-perf`.
- **WCAG 2.2 AA**: Alpha-composited contrast verified across Light, Dark, and OLED (`>= 4.5:1` text, `>= 3.0:1` UI/borders), `44px` minimum tap targets (`--faserf-tap-min`), 2px `:focus-visible` rings, and `tabular-nums` on KPIs and numeric tables.

## Templates & Scaffolds

- **`frontend-template/scaffold/`**: HA Panel starter (`@faserf/toolchain` + `@faserf/ha-ui` `^10.0.0`), `addon-ui/` (React 19 + Tailwind v4), and `jellyfin-ui/` (zero-build copy-mode).
- **`frontend-template/showcase/`**: Live `v10.0.0` showcase covering all 9 packages, 6 eco presets, 5 brand presets, density, OLED, monotone cubic charts, and 4-state async views.
- **`website-template/`**: Flagship product website + `/docs/` powered by Astro `7.5+`, `@faserf/astro-ui` `^10.0.0`, Pagefind UI, and TOC scrollspy.
- **`pages-template/`**: Astro Starlight documentation engine powered by `@faserf/tokens` `^10.0.0` and Mermaid `v13`.
- **`templates/morphe-portal/`**: Copy-mode portal migrated onto `@faserf/tokens` + `@faserf/ui-core` theme attributes.

> [!TIP]
> See [Website & Pages](WEBSITE_AND_PAGES.md) to choose between `website-template` and `pages-template`, and [Android Packages](ANDROID_PACKAGES.md) for the Jetpack Compose token consumer (`compose-designsystem`).

## Verification Commands

```bash
# Regenerate all platform token artifacts from DTCG JSON
node scripts/generate_tokens.mjs

# Check CSS + Kotlin token parity
node scripts/check_css_tokens.mjs --with-kotlin

# Run token contrast & contract tests
node --test frontend-template/shared-tokens/tokens.test.ts

# Playwright E2E across 3 viewports x 3 themes with axe-core WCAG 2.2 AA
node scripts/test_ui_e2e.mjs --themes light,dark,oled --screenshots <dir>
```

## Credits & References

- **Fritsch & Carlson (1980)** (`doi:10.1137/0717021`) — Monotone piecewise cubic Hermite interpolation used by `buildSmoothPath` in `@faserf/ui-core`.

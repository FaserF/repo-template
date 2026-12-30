---
title: Universal Frontend UI Kits (v12.6.10)
sidebar:
  label: Frontend UI Kits
---

Lockstep `@faserf/*` packages (`11.0.0`) built on one W3C DTCG `oklch()` token SSoT (`@faserf/tokens`) and one Lit 3 web component core (`@faserf/ui-core`). Preview every package and theme interactively in the [Live Playground](https://faserf.github.io/repo-template/demo/).

## DTCG `oklch()` Token Fan-Out

`node scripts/generate_tokens.mjs` compiles `frontend-template/shared-tokens/faserf-tokens.json` via `scripts/tokens/{json,css,palette,ts,ha,android}.mjs` into every platform target:

```mermaid
flowchart LR
    SRC["faserf-tokens.json\n(W3C DTCG / oklch SSoT)"] --> GEN["scripts/generate_tokens.mjs\n(+ scripts/tokens/*)"]

    GEN --> CSS["CSS Layers & Themes\nfaserf-tokens.css\nfaserf-themes.css\nfaserf-base.css"]
    GEN --> TS["Lit CSS-in-TS\nfrontend-template/ha-ui/\ntokens.css.ts"]
    GEN --> KT["Jetpack Compose Kotlin\nandroid-packages/design-tokens/\nFaserf{Color,Brand,Space,Radius,\nTypography,Motion,Glass,Tv}Tokens.kt"]
    GEN --> DART["Flutter / Dart\nfrontend-template/shared-tokens/\nfaserf_tokens.dart"]

    CSS --> WEB["@faserf/astro-ui\n@faserf/addon-ui (Tailwind v4)\n@faserf/jellyfin-ui\nwebsite-template / pages-template"]
    TS --> HA["@faserf/ha-ui\n(Lit 3 HA Panels)"]
    KT --> AND["android-packages/\ncompose-designsystem"]
    DART --> FLT["Flutter Apps"]
```

> [!IMPORTANT]
> **Edit Only the Source JSON:** Never hand-edit generated CSS, `.css.ts`, `.kt`, or `.dart` token files. Modify `frontend-template/shared-tokens/faserf-tokens.json`, run `node scripts/generate_tokens.mjs`, and verify with `node scripts/check_css_tokens.mjs --with-kotlin`.

## Packages (9)

| Package (`@faserf/*@11.0.0`) | Stack | Purpose |
| :--- | :--- | :--- |
| `@faserf/tokens` | DTCG JSON / CSS `oklch()` / Kotlin / Dart | Semantic tokens, `light-dark()`, cascade layers (`@layer faserf.tokens`), physical CSS `linear(...)` springs, `OLED_ZERO_BLUR` governor, 6 eco + 6 brand presets, self-hosted fonts |
| `@faserf/ui-core` | Lit 3 + ESM bundle | Shared custom elements, View Transitions helpers, 4-state async contract, Fritsch-Carlson cubic helper (`buildSmoothPath`), unified secret redactor (`redactor.ts`), `fmt*` formatters, `theme.ts` |
| `@faserf/addon-ui` | React 19 + Tailwind v4 | Native `<dialog>` 1:1 spring drag sheets & modals, Popover menus, `useAsyncView` + `<AsyncView>`, `@faserf/ui-core` wrappers, single-import `./tailwind.css` |
| `@faserf/ha-ui` | Lit 3 HA Panel | Modular `panel-shell/` & `config-view/`, fintech primitives, `100dvh` + safe-area, re-exported state helpers & formatters (zero SW registration) |
| `@faserf/astro-ui` | Astro 7.5+ | Modular CSS layers, Popover `Navbar` (`<= 640px` bottom dock, `>= 641px` top pill), canonical `BaseLayout`, `TokenMotionStudio` showcase controls, build-time `GitHubWidget` |
| `@faserf/jellyfin-ui` | Copy-mode CSS/JS | Token-backed dashboard/config kit with solid data cards, accessible focus rings, and `44px` tap targets |
| `@faserf/pwa-core` | Workbox / Vite PWA | Installable manifest preset (`display_override`, maskable icons, `shortcuts`, `screenshots`), offline queue, connectivity supervisor |
| `@faserf/toolchain` | Vite / Vitest / TS / ESLint | Centralized Node 24/26 build, test, lint, and tsconfig presets plus `faserf-check-size` CLI |
| `@faserf/update-client` | TypeScript | Shared update-check client, version/channel helpers, and DOMPurify-sanitized GFM markdown renderer |

## v11 Motion, Surface & Security Primitives

- **Physical CSS `linear(...)` Springs**: Generated from the DTCG motion tokens into `--faserf-spring-{snappy,fluid,bouncy,player-sheet,tab-pill,spatial-*,next-kick,glyph-swap,pause-shrink,nav-repulsion,container-morph,focus-glide,drag-settle,predictive-back}` with paired `*-duration` tokens across CSS, TypeScript (`tokens.generated.ts`), Kotlin, and Dart.
- **`OLED_ZERO_BLUR` Enforcement**: True-black OLED mode (`data-faserf-oled` in dark mode) maps to `tier0OledPure` (`blur: 0px`, `#000000` surface, `18ms` governor) to eliminate unnecessary GPU blur passes on OLED panels.
- **View Transitions & Reduced Motion**: `ui-core.css` defines shared `view-transition-name` hooks (`faserf-chrome`, `faserf-nav`, `faserf-active-pill`) and falls back gracefully when `document.startViewTransition` is unavailable or `prefers-reduced-motion: reduce` is active.
- **`<dialog>` 1:1 Spring Drag Sheets**: Native top-layer modal/sheet primitives with pointer-driven 1:1 drag tracking that settle via `--faserf-spring-drag-settle`.
- **Unified Secret Redactor (`redactor.ts`)**: `redactSecrets`, `redactDiagnosticsText`, and `redactReportText` maintain 1:1 parity with `shared/issue-reporter/redactor-rules.json` (verified in `frontend-template/v11-components.test.ts`).
- **Interactive `TokenMotionStudio`**: Live preview in `frontend-template/showcase/` exercising springs, themes, eco/brand presets, density, and OLED zero-blur mode.

## Theme, Eco, Brand & Density Model

- **HTML attributes**:
  - `data-faserf-theme="auto|light|dark"`
  - `data-faserf-oled` (boolean attribute, dark mode only)
  - `data-faserf-eco="app|ha|jellyfin|infra|nexscore|switchcraft"`
  - `data-faserf-brand="indigo-emerald|navy-cyan|fintech|media|infra|coral"`
  - `data-faserf-density="comfortable|compact"`
- **Storage keys**: `faserf-theme` (`auto|light|dark`) and `faserf-oled` (`"1"|"0"`).
- **Chrome-Only Liquid Glass**: `backdrop-filter` blur is strictly reserved for floating navigation chrome, sheets, and dialogs — never on data cards, tables, or KPI tiles. Automatically disabled under `prefers-reduced-motion: reduce`, `.faserf-low-perf`, and OLED mode.
- **WCAG 2.2 AA**: Alpha-composited contrast verified across Light, Dark, and OLED (`>= 4.5:1` text, `>= 3.0:1` UI/borders), `44px` minimum tap targets (`--faserf-tap-min`), 2px `:focus-visible` rings, and `tabular-nums` on KPIs and numeric tables.

## Templates & Scaffolds

- **`frontend-template/scaffold/`**: HA Panel starter (`@faserf/toolchain` + `@faserf/ha-ui` `^11.0.0`), `addon-ui/` (React 19 + Tailwind v4), and `jellyfin-ui/` (zero-build copy-mode).
- **`frontend-template/showcase/`**: Live `v11.0.0` showcase covering all 9 packages, 6 eco presets, 6 brand presets, density, OLED, `TokenMotionStudio`, monotone cubic charts, and 4-state async views.
- **`website-template/`**: Flagship product website + `/docs/` powered by Astro `7.5+`, `@faserf/astro-ui` `^11.0.0`, Pagefind UI, and TOC scrollspy.
- **`pages-template/`**: Astro Starlight documentation engine powered by `@faserf/tokens` `^11.0.0` and Mermaid `v13`.
- **`templates/morphe-portal/`**: Copy-mode portal migrated onto `@faserf/tokens` + `@faserf/ui-core` `v11.0.0`.

> [!TIP]
> See [Website & Pages](WEBSITE_AND_PAGES.md) to choose between `website-template` and `pages-template`, and [Android Packages](ANDROID_PACKAGES.md) for the Jetpack Compose token consumer (`:design-tokens` + `:compose-designsystem`).

## Verification Commands

```bash
# Regenerate all platform token artifacts from DTCG JSON
node scripts/generate_tokens.mjs

# Check CSS + Kotlin token parity
node scripts/check_css_tokens.mjs --with-kotlin

# Run token contrast & v11 component/redactor contract tests
node --test frontend-template/shared-tokens/tokens.test.ts

# Playwright E2E across 3 viewports x 3 themes with axe-core WCAG 2.2 AA
node scripts/test_ui_e2e.mjs --themes light,dark,oled --screenshots <dir>
```

## Credits & References

- **Fritsch & Carlson (1980)** (`doi:10.1137/0717021`) — Monotone piecewise cubic Hermite interpolation used by `buildSmoothPath` in `@faserf/ui-core`.

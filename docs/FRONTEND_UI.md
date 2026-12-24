---
title: Universal Frontend UI Kits
sidebar:
  label: Frontend UI Kits
---

Lockstep `@faserf/*` packages (`10.0.0`) built on one DTCG `oklch()` token SSoT (`@faserf/tokens`) and one Lit 3 web component core (`@faserf/ui-core`).

## Packages (9)

| Package | Stack | Purpose |
|---|---|---|
| `@faserf/tokens` | DTCG JSON / CSS `oklch()` / Kotlin / Dart | Single source of truth for semantic tokens, 3-tier solid surfaces vs chrome-only glass, fluid `clamp()` type scale, density (`comfortable\|compact`), themes (`auto\|light\|dark` + `[data-faserf-oled]`), 6 eco presets, 5 brand presets, WCAG 2.2 AA verified |
| `@faserf/ui-core` | Lit 3 + ESM bundle | Shared custom elements, unified 4-state contract (`resolveAsyncViewState`, `matchAsyncView`, `renderAsyncView`), Fritsch-Carlson monotone cubic chart helper (`buildSmoothPath`), locale-aware `fmt*` formatters, and canonical `theme.ts` runtime |
| `@faserf/addon-ui` | React 19 + Tailwind v4 | Native `<dialog>` modals, Popover menus, `useAsyncView` + `<AsyncView>`, `@faserf/ui-core` wrappers & formatters, single-import `./tailwind.css` |
| `@faserf/ha-ui` | Lit 3 HA Panel | Modular `panel-shell/` & `config-view/`, fintech primitives, `100dvh` + safe-area, re-exports `@faserf/ui-core` state helpers & formatters (zero SW registration) |
| `@faserf/astro-ui` | Astro 7 | Modular CSS layers, Popover `Navbar` (`<=640px` bottom dock, `>=641px` top pill), canonical `BaseLayout`, build-time `GitHubWidget` |
| `@faserf/jellyfin-ui` | Copy-mode CSS/JS | Token-backed dashboard/config kit with solid data cards, accessible focus rings & 44px tap targets |
| `@faserf/pwa-core` | Workbox / Vite PWA | Installable manifest preset (`display_override`, maskable icons, `shortcuts`, `screenshots`, token `theme_color`), offline queue, connectivity supervisor |
| `@faserf/toolchain` | Vite / Vitest / TS / ESLint | Centralized build, test, lint, tsconfig presets, and `faserf-check-size` CLI |
| `@faserf/update-client` | TypeScript | Shared update-check client, version/channel helpers, and sanitized GFM markdown renderer |

## Theme, Eco, Brand & Density Model (v10.0.0)

- Attributes: `html[data-faserf-theme="auto|light|dark"]`, optional `[data-faserf-oled]` (dark only), `[data-faserf-eco="app|ha|jellyfin|infra|nexscore|switchcraft"]`, `[data-faserf-brand="indigo-emerald|navy-cyan|fintech|media|infra"]`, `[data-faserf-density="comfortable|compact"]`.
- Storage keys: `faserf-theme` (`auto|light|dark`) and `faserf-oled` (`"1"|"0"`).
- **Chrome-Only Liquid Glass**: `backdrop-filter` blur is reserved for floating navigation chrome, sheets, and dialogs — NEVER on data cards, tables, or KPI tiles. Disabled under `prefers-reduced-motion: reduce` and `.faserf-low-perf`.
- **WCAG 2.2 AA**: Alpha-composited contrast checks across Light, Dark, and OLED (`>=4.5:1` text, `>=3.0:1` UI/borders), `44px` tap targets (`--faserf-tap-min`), `:focus-visible` 2px rings, and `font-variant-numeric: tabular-nums` on numeric KPIs/tables.

## Templates & Scaffolds

- **`frontend-template/scaffold/`**: HA Panel starter (`@faserf/toolchain` + `@faserf/ha-ui` `^10.0.0`), plus `addon-ui/` (React 19 + Tailwind v4) and `jellyfin-ui/` (zero-build copy-mode) starters.
- **`frontend-template/showcase/`**: Live `v10.0.0` showcase covering all 9 packages, 6 eco presets, 5 brand presets, density, OLED, monotone cubic chart, and interactive 4-state async demo.
- **`pages-template/`**: Astro Starlight documentation engine depending on `@faserf/tokens` `^10.0.0`.
- **`website-template/`**: Product website + `/docs/` powered by `@faserf/astro-ui` `^10.0.0`, Pagefind UI, collapsible mobile sidebar (`<=820px`), and TOC scrollspy.
- **`templates/morphe-portal/`**: Copy-mode portal migrated onto `@faserf/tokens` + `@faserf/ui-core` theme attributes with ARIA tabs and accessible dropzone.

## Verification

- `node scripts/generate_tokens.mjs` — regenerate CSS, Kotlin, and Dart tokens from DTCG SSoT.
- `node scripts/check_css_tokens.mjs --with-kotlin` — verify token parity.
- `node scripts/test_ui_e2e.mjs --themes light,dark,oled --screenshots <dir>` — Playwright E2E across `390x844`, `820x1180`, `1440x900` × `light`, `dark`, `oled` with axe-core WCAG 2.2 AA.

## Credits & References

- **Fritsch & Carlson (1980)** (`doi:10.1137/0717021`) — Monotone piecewise cubic Hermite interpolation used by `buildSmoothPath` in `@faserf/ui-core`.

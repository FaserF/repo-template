---
title: Universal Frontend UI Kits
sidebar:
  label: Frontend UI Kits
---

Lockstep `@faserf/*` packages (`7.0.0`) built on one oklch token layer (`@faserf/tokens`) and one Lit 3 web component core (`@faserf/ui-core`).

## Packages

| Package | Stack | Purpose |
|---|---|---|
| `@faserf/tokens` | CSS `oklch()` / DTCG | Semantic tokens, solid data surfaces vs chrome-only glass, fluid `clamp()` type scale, density (`comfortable\|compact`), themes (`auto\|light\|dark` + `[data-faserf-oled]`), eco presets (`ha\|jellyfin\|infra\|app`), WCAG 2.2 AA verified |
| `@faserf/ui-core` | Lit 3 + ESM bundle | Shared custom elements, unified 4-state contract (`resolveAsyncViewState`, `matchAsyncView`, `renderAsyncView`), Fritsch-Carlson monotone cubic chart helper (`buildSmoothPath`), locale-aware formatters (`fmtNumber`, `fmtCurrency`, `fmtDate`, `fmtRelative`, `fmtBytes`, `fmtDuration`), and canonical `theme.ts` runtime |
| `@faserf/addon-ui` | React 19 + Tailwind v4 | Native `<dialog>` modals, Popover menus, `useAsyncView` + `<AsyncView>`, `@faserf/ui-core` wrappers & formatters, single-import `./tailwind.css` |
| `@faserf/ha-ui` | Lit 3 HA Panel | Modular `panel-shell/` (mobile topbar overflow guards, safe bottom dock padding) & `config-view/`, fintech primitives (`ha-seg-group`, `ha-status-pill`, `ha-greeting-bar`, `ha-briefing-strip`, `ha-brand-badge`, `ha-disclosure`, `renderGreetingHeader`, `renderBriefingStrip`), `100dvh` + safe-area, re-exports `@faserf/ui-core` state helpers & formatters (zero SW registration) |
| `@faserf/astro-ui` | Astro 7 | Modular CSS layers, Popover `Navbar` (`<=640px` bottom dock, `>=641px` top pill), canonical `BaseLayout`, build-time `GitHubWidget` |
| `@faserf/jellyfin-ui` | Copy-mode CSS/JS | Token-backed dashboard/config kit with solid data cards, accessible focus rings & 44px tap targets |
| `@faserf/pwa-core` | Workbox / Vite PWA | Installable manifest preset (`display_override`, maskable icons, `shortcuts`, `screenshots`, token `theme_color`), offline queue, connectivity supervisor |
| `@faserf/toolchain` | Vite / Vitest / TS / ESLint | Centralized build, test, lint, tsconfig presets, and `faserf-check-size` CLI |

## Theme, Surface & Density Model (v6)

- Attributes: `html[data-faserf-theme="auto|light|dark"]`, optional `[data-faserf-oled]` (dark only), `[data-faserf-eco="ha|jellyfin|infra|app"]`, `[data-faserf-density="comfortable|compact"]`.
- Storage keys: `faserf-theme` (`auto|light|dark`) and `faserf-oled` (`"1"|"0"`).
- **Glass vs. Solid Surfaces**: Liquid Glass blur is reserved for navigation/chrome (top nav, bottom dock, sheets, dialogs). Data surfaces (tables, list cards, KPI stats) use solid `--faserf-surface` tokens.
- **Adaptive Shell Breakpoint**: Mobile bottom dock at `<=640px`; desktop/tablet top pill or rail at `>=641px`, with `100dvh`, `env(safe-area-inset-*)`, `44px` tap targets (`--faserf-tap-min`), `:focus-visible` rings, and `prefers-reduced-motion: reduce`.
- Home Assistant panels follow `hass.themes.darkMode` / `--primary-background-color` luminance when set to `auto` and never register a Service Worker.

## Shared Web Components, State Contract & Formatters (`@faserf/ui-core`)

- **Components**: `<faserf-app-shell>`, `<faserf-footer>`, `<faserf-theme-switch>`, `<faserf-about-sheet>` (`<dialog>`), `<faserf-empty-state>`, `<faserf-error-state>` (`retry` event), `<faserf-skeleton>`, `<faserf-status-banner>` (`faserf:sw-need-refresh`, `faserf:sw-offline-ready`, and `offline`/`online`), `<faserf-toast>`, `<faserf-card>`, `<faserf-stat>`, `<faserf-data-table>` (responsive via `@container`).
- **4-State Data Contract**: Every async view resolves into `loading` (`<faserf-skeleton>`) | `empty` (`<faserf-empty-state>`) | `error` (`<faserf-error-state>` with retry) | `data` via `resolveAsyncViewState`, `matchAsyncView`, `renderAsyncView` (Lit), or `useAsyncView` + `<AsyncView>` (React).
- **Safe Formatters**: `fmtNumber`, `fmtCurrency`, `fmtDate`, `fmtDateTime`, `fmtRelative`, `fmtBytes`, `fmtDuration`, `fmtValue`, `errorMessage` — locale resolved from `opts.locale` → `hass.locale.language` → `<html lang>` → `navigator.language`, with `"—"` fallback so `undefined`, `null`, `NaN`, `Invalid Date`, and `[object Object]` never reach the DOM.

## Per-Framework Usage

- **React / Add-on UI**: import `@faserf/addon-ui/tailwind.css` once; use `useFaserfTheme`, `useAsyncView`, `AsyncView`, `fmtNumber`/`fmtDate`/etc., `ModalSheet`, `AboutModal`, `CommandPalette`, `LangDropdown`, `ThemeSwitch`, `DataTable`, `EmptyState`, `ErrorState`, `Skeleton`.
- **Home Assistant Panel (Lit 3)**: import `renderAsyncView`, `fmt*`, and shell/config helpers from `@faserf/ha-ui`; panels keep zero Service Worker registration.
- **Astro 7 / Pages**: import `BaseLayout`, `Navbar`, `Footer`, `GitHubWidget` (build-time fetch using `GITHUB_TOKEN` when present, explicit rate-limit/error states).
- **Jellyfin / Go / PHP (no Node build)**: copy `@faserf/ui-core/bundle` (`dist/ui-core.js` + `dist/ui-core.css`) and `@faserf/jellyfin-ui/style.css`.

## Migration Notes (v5 → v6)

- Bump all `@faserf/*` dependencies/peers to `^6.0.0`.
- Replace ad-hoc loading/empty/error ternaries with `renderAsyncView` (Lit) or `useAsyncView` + `<AsyncView>` (React).
- Replace manual `toLocaleString()` / `String(x)` formatting with `fmtNumber`, `fmtCurrency`, `fmtDate`, `fmtRelative`, `fmtBytes`, `fmtDuration`, or `fmtValue`.
- Keep glass blur on chrome only; use solid `--faserf-surface` on data cards, tables, and KPI tiles.
- Use `.github/workflows/reusable-ui-e2e.yml` for Playwright multi-viewport (`390x844`, `820x1180`, `1440x900`) × `light`/`dark` + axe-core + PWA E2E verification.

## Centralized Toolchain (`@faserf/toolchain`)

Child repositories depend only on `@faserf/toolchain` (plus their UI kit such as `@faserf/ha-ui` or `@faserf/addon-ui`) instead of duplicating `vite`, `vitest`, `typescript`, `lit`, `happy-dom`, `vite-plugin-compression2`, `eslint`, `prettier`, `@vitejs/plugin-react`, `tailwindcss`, and `scripts/check-size.mjs`.

- **Vite HA Panel (`@faserf/toolchain/vite/ha-panel`)**: `defineHaPanelConfig({ domain, fileName?, entry?, outDir?, kind?, repoMeta?, sizeBudgetKb?, extra? })` — ES library build to `../custom_components/<domain>/static/<kind>` with `.gz`/`.br` sidecars, lazy `virtual:ha-repo-meta`, and optional Brotli budget gate.
- **Vite Add-on (`@faserf/toolchain/vite/addon`)**: `defineAddonConfig({ outDir?, base?, alias?, manualChunks?, tailwind?, sourcemap?, proxy?, extra? })` — React 19 + Tailwind v4 preset with `base: "./"` for HA Ingress.
- **Vitest (`@faserf/toolchain/vitest`)**: `defineFaserfVitest({ environment?, haRepoMeta?, coverage?, plugins?, test? })` — defaults to `happy-dom`.
- **ESLint (`@faserf/toolchain/eslint`)**: Flat config array (`export { default } from "@faserf/toolchain/eslint";`) or `defineFaserfEslint({ ignores?, node? })`.
- **TypeScript Presets**: `@faserf/toolchain/tsconfig/base.json`, `@faserf/toolchain/tsconfig/lit.json`, `@faserf/toolchain/tsconfig/react.json`.
- **Bundle Size Gate (`faserf-check-size`)**: CLI binary verifying `.br`/`.gz` sidecars against CLI args (`<file>=<kb>[:label]`) or `package.json` `faserf.sizeBudgets`.

## Credits & References

- **[Fritsch & Carlson (1980)](https://doi.org/10.1137/0717021)** — Monotone piecewise cubic Hermite interpolation used by `buildSmoothPath` in `@faserf/ui-core` to prevent curve overshoot on sparse or steep time series.

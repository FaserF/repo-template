---
title: Universal Frontend UI Kits
sidebar:
  label: Frontend UI Kits
---

# Universal Frontend UI Kits — Design System v5.0.0

Lockstep `@faserf/*` packages (`5.0.0`) built on one oklch token layer (`@faserf/tokens`) and one Lit 3 web component core (`@faserf/ui-core`).

## Packages

| Package | Stack | Purpose |
|---|---|---|
| `@faserf/tokens` | CSS `oklch()` / DTCG | Semantic tokens, themes (`auto\|light\|dark` + `[data-faserf-oled]`), eco presets (`ha\|jellyfin\|infra\|app`), cascade layers |
| `@faserf/ui-core` | Lit 3 + ESM bundle | Shared custom elements + canonical `theme.ts` runtime (`dist/ui-core.js` + `dist/ui-core.css` for copy-mode) |
| `@faserf/addon-ui` | React 19 + Tailwind v4 | Native `<dialog>` modals, Popover menus, `@faserf/ui-core` wrappers, single-import `./tailwind.css` |
| `@faserf/ha-ui` | Lit 3 HA Panel | Modular `panel-shell/` & `config-view/`, `100dvh` + safe-area, re-exports `@faserf/ui-core` |
| `@faserf/astro-ui` | Astro 7 | Modular CSS layers, Popover `Navbar`, canonical `BaseLayout`, build-time `GitHubWidget` |
| `@faserf/jellyfin-ui` | Copy-mode CSS/JS | Token-backed dashboard/config kit with accessible focus rings & live-region toasts |
| `@faserf/pwa-core` | Workbox / Vite PWA | Installable manifest preset, offline queue, connectivity supervisor |

## Theme & Attribute Model (v5)

- Attributes: `html[data-faserf-theme="auto|light|dark"]`, optional `[data-faserf-oled]` (dark only), `[data-faserf-eco="ha|jellyfin|infra|app"]`.
- Storage keys: `faserf-theme` (`auto|light|dark`) and `faserf-oled` (`"1"|"0"`).
- Legacy migration (automatic in `@faserf/ui-core/theme` and `BaseLayout.astro`): `glass` → `dark`, `minimal` → `light`, `oled` → `dark` + `oled`, `data-theme` → `data-faserf-theme`.
- Home Assistant panels follow `hass.themes.darkMode` / `--primary-background-color` luminance when set to `auto`.

## Shared Web Components (`@faserf/ui-core`)

`<faserf-app-shell>`, `<faserf-footer>`, `<faserf-theme-switch>`, `<faserf-about-sheet>` (`<dialog>`), `<faserf-empty-state>`, `<faserf-error-state>` (`retry` event), `<faserf-skeleton>`, `<faserf-status-banner>` (`faserf:sw-need-refresh` / `faserf:sw-offline-ready`), `<faserf-toast>`, `<faserf-card>`, `<faserf-stat>`, `<faserf-data-table>` (responsive via `@container`).

## Per-Framework Usage

- **React / Add-on UI**: import `@faserf/addon-ui/tailwind.css` once; use `useFaserfTheme`, `ModalSheet`, `AboutModal`, `CommandPalette`, `LangDropdown`, `ThemeSwitch`, `DataTable`, `EmptyState`, `ErrorState`, `Skeleton`.
- **Home Assistant Panel (Lit 3)**: import from `@faserf/ha-ui`; panels keep zero Service Worker registration.
- **Astro 7 / Pages**: import `BaseLayout`, `Navbar`, `Footer`, `GitHubWidget` (build-time fetch using `GITHUB_TOKEN` when present, explicit rate-limit/error states).
- **Jellyfin / Go / PHP (no Node build)**: copy `@faserf/ui-core/bundle` (`dist/ui-core.js` + `dist/ui-core.css`) and `@faserf/jellyfin-ui/style.css`.

## Migration Notes (v4 → v5)

- Bump all `@faserf/*` dependencies/peers to `^5.0.0`.
- Replace `data-theme` / `glass` / `minimal` checks with `data-faserf-theme` + `[data-faserf-oled]`.
- Replace custom modal backdrops with native `<dialog>` (`showModal()`) and `aria-haspopup="listbox"` button menus with `popover="auto"` + `aria-haspopup="menu"`.
- Replace hardcoded `100vh` with `100dvh` + `env(safe-area-inset-*)` and small tap targets with `var(--faserf-tap-min)` (`44px`).
- Add `@import "@faserf/addon-ui/tailwind.css";` in Tailwind v4 consumer apps.

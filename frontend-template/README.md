# Universal Home Assistant Panel & Add-on UI Kit

Canonical, framework-dual UI standard for Home Assistant Integrations (`Lit 3 + Vite + Brotli`) and Home Assistant Apps / Add-ons (`React 19 + Tailwind v4`).

## Architecture

- `shared-tokens/faserf-tokens.css` — Framework-agnostic CSS custom properties (HA Light/Dark adaptive glassmorphism + `[data-theme="oled"]`, spring curves, shimmer skeletons).
- `ha-ui/` — Lit 3 primitives (`primitives.ts`), dynamic Entity & Attribute Overview (`overview-view.ts` with `hass-more-info` + inline controls), multi-step HA Options Flow renderer (`config-view.ts` with rich selectors & dynamic `ⓘ` info buttons + README fallback), and universal About/README/Open-Issues page (`about-view.ts` with linked attribution).
- `ha-panel-shell.ts` — Sticky 56px HA topbar, Revera-style floating bottom pill dock, and `resolveInitialPanelRoute` (`?config_entry=<id>` redirects directly into Settings).
- `vite-repo-meta.ts` — Build-time Vite plugin (`virtual:ha-repo-meta`) reading `.github/repo-config.yml` (`frontend.panel`), `manifest.json`, `translations/en.json` / `strings.json`, `LICENSE`, `THIRD_PARTY_NOTICES.md`, and `README.md` sections with zero HA runtime disk I/O.
- `addon-ui/` — React 19 components (`FloatingDock.tsx`, `GlassCard.tsx`, `SkeletonBlock.tsx`, `AboutModal.tsx`, `OpenIssuesList.tsx`) for HA Add-on Ingress web UIs.
- `jellyfin-ui/` — Zero-dependency ES/global UI kit (`faserf-jellyfin-ui.css`, `jellyfin-ui.js`) built on `faserf-tokens.css` for Jellyfin plugin Dashboard & Seerr-style profile/provider pages.
- `scaffold/` — Starter 4-area panel (`panel/src/index.ts`, `panel/src/views/home-view.ts`, `panel/src/views/custom-view.ts`), `vite.panel.config.ts.template`, `check-size.mjs.template` (`<= 95 KB` Brotli budget), and `panel_loader.py.template`.

## Opt-In Configuration

Enable and customize in `.github/repo-config.yml` (see [docs/CONFIGURATION.md](../docs/CONFIGURATION.md)):

```yaml
frontend:
  enabled: true
  mode: ha-panel # or addon-ui
  panel:
    show_in_sidebar: false # true for rich UIs
    start_tab: overview # overview | custom | settings | about
    overview_mode: default # default | subpage | disabled
    custom_subpage:
      enabled: true
      id: custom
      label: Details
```

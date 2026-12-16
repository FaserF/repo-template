# Universal Home Assistant Panel & Add-on UI Kit

Canonical, framework-dual UI standard for Home Assistant Integrations (`Lit 3 + Vite + Brotli`) and Home Assistant Apps / Add-ons (`React 19 + Tailwind v4`).

## Architecture

- `shared-tokens/faserf-tokens.css` — Framework-agnostic CSS custom properties (HA Light/Dark adaptive glassmorphism + `[data-theme="oled"]`, spring curves, shimmer skeletons).
- `ha-ui/` — Lit 3 primitives (`primitives.ts`), dynamic HA Options Flow renderer (`config-view.ts`), universal About/README/Open-Issues page (`about-view.ts`), and tokens (`tokens.css.ts`).
- `ha-panel-shell.ts` — Sticky 56px HA topbar + Revera-style floating bottom pill dock with detached circular `Config & About` button.
- `vite-repo-meta.ts` — Build-time Vite plugin (`virtual:ha-repo-meta`) reading `manifest.json`, `LICENSE`, `THIRD_PARTY_NOTICES.md`, and `README.md` sections with zero HA runtime disk I/O.
- `addon-ui/` — React 19 components (`FloatingDock.tsx`, `GlassCard.tsx`, `SkeletonBlock.tsx`, `AboutModal.tsx`, `OpenIssuesList.tsx`) for HA Add-on Ingress web UIs.
- `jellyfin-ui/` — Zero-dependency ES/global UI kit (`faserf-jellyfin-ui.css`, `jellyfin-ui.js`) built on `faserf-tokens.css` for Jellyfin plugin Dashboard & Seerr-style profile/provider pages.
- `scaffold/` — Starter panel (`panel/src/index.ts`, `panel/src/views/home-view.ts`), `vite.panel.config.ts.template`, `check-size.mjs.template` (`<= 75 KB` Brotli budget), and `panel_loader.py.template`.

## Opt-In Configuration

Enable in `.github/repo-config.yml` (see [docs/CONFIGURATION.md](../docs/CONFIGURATION.md)):

```yaml
frontend:
  enabled: true
  mode: ha-panel # or addon-ui
```

# Universal Frontend UI Kits (`@faserf/tokens`, `@faserf/pwa-core`, `ha-ui`, `addon-ui`, `astro-ui`) — v4.0.0

Centralized UI primitives, consumer Neo-Fintech components, standalone HA PWA + configurable OIDC/Ingress auth bridge, adaptive performance throttling, and two-tier offline resilience shared via `FaserF/repo-template`. See [Configuration](CONFIGURATION.md) to enable opt-in syncing.

## 1. Shared Design Tokens (`@faserf/tokens` v3.0.0)

- **HA-Adaptive Glassmorphism & 4 Themes**: Dark, Light, OLED (`data-theme="oled"`), and Minimal, plus semantic accent presets (`[data-faserf-accent="cyan"|"emerald"|"indigo"|"amber"|"coral"]`, Cyan default).
- **Non-Linear Motion & Feedback**: `.faserf-nonlinear-spin`, `.faserf-nonlinear-pulse`, `.faserf-menu-in/out`, `.faserf-scale-in`, `.faserf-slide-up/down`, `.faserf-shake`, `.faserf-skeleton-glow`, and opt-in Cyan-anchored `.faserf-neon-aura`.
- **Adaptive Low Performance Mode**: `.faserf-low-perf` (and `.low-perf` alias) suppresses transitions, animations, `backdrop-filter`, and ambient glows on constrained devices, low battery, `saveData`, or sustained main-thread load.
- **Accessibility & Legibility**: `:focus-visible` accent rings, dark/light `<select>`/`<option>` contrast fixes, horizontal table scroll arrows, and thin scrollbars.

## 2. Two-Tier PWA & Offline Resilience (`@faserf/pwa-core` v3.0.0)

- **Standalone Web/SPA/Add-on/Astro/Pages**: Full Workbox preset (`createFaserfPwaConfig`), scope-safe `sw-custom.js`, `OfflineMutationQueue` (max 50, exponential backoff, fail-fast on 502/503/504, 4xx discard, 5m expiry + 2m decision cache), `NetworkSupervisor`, `FaserfPerformanceEngine`, and dynamic Canvas status favicon.
- **Embedded HA Panels (`ha-panel`)**: Lightweight resilience controller (`ha-ui/resilience.ts`) with offline queue, reconnect banner, performance engine, and table scroll indicators — **strictly zero Service Worker registration** so Home Assistant keeps sole SW ownership.

## 3. Lit 3 HA Panel Kit (`frontend-template/ha-ui/`)

- `ha-panel-shell.ts`, `config-view.ts`, `about-view.ts`, `chat.ts`, `resilience.ts`, plus `renderNonLinearLoader`, `renderCopyableValue`, and `renderKeyboardShortcutsModal`.

## 4. React 19 Add-on Kit (`frontend-template/addon-ui/`)

- Existing kit (`FloatingDock`, `GlassCard`, `SkeletonBlock`, `AboutModal`, `OpenIssuesList`, `ChatStream`) plus v3.0 additions: `NonLinearLoader`, `KeyboardShortcutsModal`, `CopyableCell`, `ChangelogModal`, `OfflineStatusBanner`, and hooks (`usePerformanceEngine`, `useNetworkResilience`, `useOptimisticState`, `useUrlState`, `useTableScrollIndicators`).

## 5. Astro & Pages (`astro-ui` & `pages-template`)

- `BaseLayout.astro` supports `accentPreset`, `enablePerfEngine` (default `true`), and optional `pwaSwUrl`.

## 6. Fleet-Wide PWA Migration Checklist (Standalone Add-ons & Web Apps)

1. Generate icons and `manifest.webmanifest` from the repo's master `icon.png`:
   ```bash
   python scripts/generate_pwa_assets.py --source icon.png --out-dir web/public --name "<App Name>" --short-name "<Short>" --theme-color "#03a9f4" --bg-color "#070a0f"
   ```
2. Copy `frontend-template/pwa-core/src/sw-custom.js` into `web/public/sw-custom.js` and wire `VitePWA(createFaserfPwaConfig({ ... }))` in `vite.config.ts` with relative `start_url: "."` / `scope: "."` for Home Assistant Ingress compatibility.
3. In `App.tsx`, wire `usePerformanceEngine()`, `useNetworkResilience()`, `useUrlState()`, `<OfflineStatusBanner />`, and a `beforeinstallprompt` install trigger.
4. On the backend HTTP server, serve `sw.js`, `sw-custom.js`, `manifest.webmanifest`, and `index.html` with `Cache-Control: no-store, no-cache, must-revalidate`.
5. Keep embedded `ha-panel` UIs strictly free of Service Worker registration so Home Assistant retains sole SW ownership.

Roll out across `@FaserF` repositories via `scripts/fleet_template_sync.py` (opt-in via `repo-config.yml`).

## 7. v4.0 Neo-Fintech Primitives & Standalone HA PWA Bridge

- **Tokens (`@faserf/tokens` v4.0.0)**: `.faserf-num` (`tabular-nums`), `.faserf-privacy-val` + `[data-faserf-privacy="hidden"]` blur mask, `--faserf-gain/--faserf-loss`, `--faserf-hairline`, calibrated Light/Dark/OLED/Minimal surfaces.
- **Lit 3 HA UI (`@faserf/ha-ui` v4.0.0)**: `fintech-primitives.ts` (`renderBentoKpiCard`, `renderPrivacyToggle`, `renderSafeToSpendGauge`, `renderGroupedListHeader`, `renderFab`, `renderPullToRefreshBar`), `bottom-sheet.ts` (`renderBottomSheet`), `command-palette.ts` (`renderCommandPalette`), `standalone-bridge.ts` (`createStandaloneHass`).
- **React 19 Add-on UI (`@faserf/addon-ui` v4.0.0)**: `BentoKpiCard`, `PrivacyValue`, `CommandPalette`.
- **Python Backend (`faserf-ha-templates` v2.6.0)**: `standalone_pwa.py` (`StandalonePwaConfig`, `async_setup_standalone_pwa`) registers `/api/{domain}/pwa/`, `/manifest.webmanifest`, `/sw.js`, `/session`, and `/rpc` with configurable auth modes:
  - `ingress_only` (default): requires Home Assistant session / Ingress auth.
  - `oidc`: cryptographically validates `X-OIDC-Access-Token` via `hass-oidc-server` (`custom_components.oidc_provider.token_validator.validate_access_token`) and enforces `allowed_groups`.
  - `none`: unauthenticated access (not recommended; logs startup warning).

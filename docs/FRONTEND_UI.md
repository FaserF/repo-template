# Universal Frontend UI Kits (`@faserf/tokens`, `@faserf/pwa-core`, `ha-ui`, `addon-ui`, `astro-ui`) — v3.0.0

Centralized UI primitives, adaptive performance throttling, and two-tier offline resilience shared via `FaserF/repo-template`. See [Configuration](CONFIGURATION.md) to enable opt-in syncing.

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

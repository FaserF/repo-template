# Universal Frontend UI Kits (`ha-ui` & `addon-ui`)

Centralized UI primitives inspired by **Revera Media Hub** and **Finance Hub**, shared via `FaserF/repo-template`. See [Configuration](CONFIGURATION.md) to enable opt-in syncing.

## 1. Shared Design Tokens (`shared-tokens/faserf-tokens.css`)

- **HA-Adaptive Glassmorphism**: Automatically inherits `--primary-background-color`, `--ha-card-background`, and `--primary-color` in Home Assistant Light and Dark themes.
- **Standalone OLED Dark**: Apply `data-theme="oled"` for standalone Ingress apps (`hassio-addons`).
- **60fps Spring Physics**: `--faserf-spring: cubic-bezier(0.22, 1, 0.36, 1)`, `.faserf-gpu-layer`, and `.faserf-skeleton` shimmer loaders with automatic `prefers-reduced-motion` support.

## 2. Lit 3 HA Panel Kit (`frontend-template/ha-ui/`)

- `ha-panel-shell.ts`: Sticky 56px HA topbar + Revera-style floating bottom thumb pill + detached circular `Config & About` button.
- `vite-repo-meta.ts`: Build-time `virtual:ha-repo-meta` plugin reading `manifest.json`, `LICENSE`, `THIRD_PARTY_NOTICES.md`, and `README.md` headings.
- `config-view.ts`: Dynamic Home Assistant `OptionsFlow` renderer (`/api/config/config_entries/options/flow`).
- `about-view.ts`: Repo metadata, links, license, credits, chaptered README reader, and live Open GitHub Issues.
- `chat.ts`: Reusable glassmorphic chat thread, streaming/status pills, and prompt composer (`ha-agy-headless`, AI assistants, messaging panels).

## 3. React 19 Add-on Kit (`frontend-template/addon-ui/`)

Synced into `hassio-addons/.shared/addon_ui/` and distributed by `sync_shared_base.py --check`:

- `FloatingDock.tsx`, `GlassCard.tsx`, `SkeletonBlock.tsx`, `AboutModal.tsx`, `OpenIssuesList.tsx`, and `ChatStream.tsx` (ready for `whatsapp`, `AegisBot`, and AI add-ons).

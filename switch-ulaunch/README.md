# Centralized Nintendo Switch CFW Integration (`switch-ulaunch`)

All Nintendo Switch CFW C++17 source code, design-token sync, build scripts, and host unit tests live here so consumer repositories (e.g. `FaserF/cevlon`) stay lean with only a thin `brand-theme.json`.

## Architecture (3-Part Stack)

1. **Standalone Full-RAM TV App (`app/`)** — `cevlon-tv.nro` + `.nacp` + optional signed `.nsp` (via `hacBrewPack` when `SWITCH_PROD_KEYS` is configured). Uses SDL2/SDL2_ttf + `libmpv` with a 4-tab `TV_TONAL_GLASS` UI:
   - **Home:** Installed Switch games (`ns`), homebrew `.nro`s (`sdmc:/switch/`), and Jellyfin Continue Watching.
   - **Media:** Jellyfin & YouTube resolved via Cevlon Hub (`/api/v1/cinema/*`, `/api/v1/video/*`) and played via native `libmpv`.
   - **Music:** Playlists/radio playback in-app or handed off to `cevlon-audio` for persistent playback inside Switch games.
   - **Settings:** Zero-Touch TV QR Pairing (`/api/v1/auth/tv/pair/*` + `/api/v1/switch/bootstrap`), manual `swkbd` fallback, sysmodule installer (disables legacy `switch-assistant`), and optional **uLaunch Home Menu toggle**.
2. **Atmosphere Sysmodules & HUD Overlay (replaces `ErSeraph/switch-assistant`)**:
   - `sysmodule/` (`00FF000043455601`, `1.5 MB` heap) — Self-contained MQTT 3.1.1 client publishing LWT availability, `cevlon/device/{id}/discovery`, and delta `telemetry`; receives `notify`, `power`, `screen`, `brightness`, and `media_player` commands.
   - `audio-sysmodule/` (`00FF000043455602`, `2.0 MB` heap) — Streams S16LE PCM from Cevlon Hub `/api/v1/switch/audio-stream` directly to `libnx` `audout`.
   - `hud-overlay/` (`cevlon-hud.ovl`) — Real `libtesla` (`tsl::Overlay`) Ultrahand/Tesla overlay showing incoming HA HUD popups and quick background-music / uLaunch / sleep controls.
3. **Optional `XorTroll/uLaunch` v1.2.7 Home Menu Replacement (`theme/cevlon-tv/`)** — `0100000000001000`, bundled from the pinned official release as `exefs.nsp.disabled` (**disabled by default**). Styled from `tokens/tv-tonal-glass.json` + `shared/tv-ui-core/.../TvTheme.kt` via `scripts/sync_design_tokens.py`.

## CI Cadence

- Zero Switch CI jobs on regular PRs/commits.
- Runs pytest (including `host_cpp_tests.cpp` when `g++`/`clang++` is available) and `devkitpro/devkita64` builds on **stable releases** (mirroring `linux-tvos`) via `reusable-switch-ulaunch.yml` + `reusable-release-assets.yml`, or manual `workflow_dispatch`.

## Credits & Licenses

- **[XorTroll/uLaunch](https://github.com/XorTroll/uLaunch)** — GPL-2.0 (v1.2.7 pinned in `upstream.json`).
- **[ppkantorski/libtesla](https://github.com/ppkantorski/libtesla)** / **WerWolv/libtesla** — GPL-2.0 (Switch overlay UI library).
- **[ErSeraph/switch-assistant](https://github.com/ErSeraph/switch-assistant)** — MIT License, Copyright (c) 2026 ErSeraph (inspiration for Atmosphere MQTT sysmodule & in-game notification overlay).
- **devkitPro (`devkitA64` / `libnx`)**, **SDL2 / SDL2_image / SDL2_ttf**, and **libmpv / FFmpeg**.

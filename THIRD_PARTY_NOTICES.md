# Third-Party Notices & Credits

This project incorporates design patterns, components, or bundled assets from the following open-source projects:

- **BarYamin/antigravity-mobile-addon** (MIT License) — Mobile-first chat timeline UX, `/btw` side-question pattern, Minimal theme & bundled IBM Plex typography inspiration (incl. contributors such as `@domgrimm`).
- **oranmcclintock/quotanap** (MIT License) — Quota-aware checkpointing, 0-token `/usage` polling, burn-velocity & spike circuit breakers, and `.quotanap/handoff.json` schema.
- **IBM Plex Sans & IBM Plex Mono** (SIL Open Font License 1.1) — Bundled locally in `shared-tokens/fonts/` for zero-CDN offline rendering.
- **XorTroll/uLaunch** (GPL-2.0, `https://github.com/XorTroll/uLaunch`, release `1.2.7`, commit `6e0e1de633eec601fb527aadb602abe3bc817541`) — Optional Nintendo Switch HOME Menu replacement (`exefs.nsp.disabled`) and v3 theme format used by `switch-ulaunch/`.
- **ppkantorski/libtesla / WerWolv/libtesla** (GPL-2.0, `https://github.com/ppkantorski/libtesla`, commit `ad172e5e87a293725998114f67e2b0e951594fd9`) — Ultrahand / Tesla Switch overlay framework used by `switch-ulaunch/hud-overlay/`.
- **rlaphoenix/hacBrewPack** (GPL-2.0, `https://github.com/rlaphoenix/hacBrewPack`, commit `745b16ecfc9ce055743067d200572204cb2aac6c`) — Switch NCA/NSP packer used by `switch-ulaunch/overlay/standalone/scripts/build_nsp.sh` when `SWITCH_PROD_KEYS` is provided.
- **switchbrew/nx-hbloader** (ISC License, `https://github.com/switchbrew/nx-hbloader`, commit `82b95122c5ae8dc059bf23893ba7623c72c86773`) — Homebrew NRO loader compiled with `DEFAULT_NRO` pointing to `sdmc:/switch/cevlon-tv/cevlon-tv.nro` for the optional signed forwarder `.nsp`.
- **ErSeraph/switch-assistant** (MIT License, Copyright (c) 2026 ErSeraph, `https://github.com/ErSeraph/switch-assistant`) — Architectural inspiration for the Nintendo Switch Atmosphere MQTT background sysmodule and in-game Home Assistant notification overlay.
- **devkitPro (`devkitA64` / `libnx`)**, **SDL2 / SDL2_image / SDL2_ttf**, and **libmpv / FFmpeg** — Nintendo Switch homebrew cross-compilation toolchain and native media/UI playback stack.

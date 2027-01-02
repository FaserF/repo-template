# Changelog

## 12.7.7 (2027-01-02)

### ✨ New Features

- **settings-ui,pwa:** Add fullBleed CustomSlot, collapsible sub-page search, bottom insets ([fa9d6a67](https://github.com/FaserF/repo-template/commit/fa9d6a67))

### 🐛 Bug Fixes

- **updater-ui,designsystem:** FlowRow hero actions, opaque touch-blocking mini-player, softWrap=false ([746e7931](https://github.com/FaserF/repo-template/commit/746e7931))
- **plugin-hub-ui:** Prevent tab truncation, crushed Update All, and multi-row filter chips ([bdcc61ef](https://github.com/FaserF/repo-template/commit/bdcc61ef))
- **pages:** Ignore code/attribute tags in h1/footer counts and support admin/www vendor fallback ([80009b53](https://github.com/FaserF/repo-template/commit/80009b53))

## 12.7.6 (2027-01-02)

### ✨ New Features

- **agy-suite:** Integrate busy-agy live mascot animations and swapper ([3fb6bf09](https://github.com/FaserF/repo-template/commit/3fb6bf09))
- **android-packages:** Block finance notices on shared screens, word-boundary window alerts, and enrich problem details ([a9dc15e9](https://github.com/FaserF/repo-template/commit/a9dc15e9))

### 🐛 Bug Fixes

- **video-engine,media-core:** Proxy ip-bound googlevideo urls and fix stream proxy mime detection ([ac307f28](https://github.com/FaserF/repo-template/commit/ac307f28))
- **designsystem:** Show Idle instead of Paused for blank remote media targets ([8a89b946](https://github.com/FaserF/repo-template/commit/8a89b946))

### ⚡ Performance

- **eyecare:** Remove TV HW-accel overlay flag, double-alpha plane blend, and no-op main-thread posts ([cbd6b861](https://github.com/FaserF/repo-template/commit/cbd6b861))

### 🎨 UI / Translations

- **ui:** Rebuild agy-suite settings.html for OLED tokens and add forceMobile/tablet bottomBar to ResponsiveAppShell ([155043ee](https://github.com/FaserF/repo-template/commit/155043ee))
- **ui:** Fix ResponsiveAppShell double nav, theme KeyboardShortcutsModal, OLED blur, TV focus/panel, and hero FlowRow ([e8000a27](https://github.com/FaserF/repo-template/commit/e8000a27))

### 📚 Documentation

- **readme:** Detect.NET target framework major version from csproj for jellyfin-plugin prereqs ([71b50c47](https://github.com/FaserF/repo-template/commit/71b50c47))

## 12.7.5 (2027-01-01)

### 🐛 Bug Fixes

- **build-runners:** Sync JDK 25 android builder headless libs, JAVA_25_HOME, and 8g memory default ([20e50812](https://github.com/FaserF/repo-template/commit/20e50812))
- **eco001:** Exempt user-agent headers and addon_repository constants ([#78](https://github.com/FaserF/repo-template/issues/78)) ([1172cf72](https://github.com/FaserF/repo-template/commit/1172cf72))
- **ui-contract:** Skip standalone page checks for preview iframe sandboxes ([9e38bb17](https://github.com/FaserF/repo-template/commit/9e38bb17))

## 12.7.4 (2026-12-31)

### 🐛 Bug Fixes

- **ci,bots,frontend:** Gate exemptions, opt-out bot switches, pointer capture & tree-shaking ([#77](https://github.com/FaserF/repo-template/issues/77)) ([2619219c](https://github.com/FaserF/repo-template/commit/2619219c))

## 12.7.3 (2026-12-31)

### ✨ New Features

- **plugin-core:** Add PluginOptionsReader and all SandboxedLauncherPlugin facet bindings ([1ef80ab7](https://github.com/FaserF/repo-template/commit/1ef80ab7))
- **widgets,notify:** Add AUTO_BESPOKE domain surfaces, quiet bridge channel v3, and drawer accents ([efa318d7](https://github.com/FaserF/repo-template/commit/efa318d7))
- **contracts,android:** Sync transit subapp, 89 plugins, updater ref, and deep links ([9741e74f](https://github.com/FaserF/repo-template/commit/9741e74f))

### 🐛 Bug Fixes

- **pwa-core,encoding:** Add transit subapp to catalog and skip generated static bundles in encoding check ([036f9ecd](https://github.com/FaserF/repo-template/commit/036f9ecd))
- **agy-suite:** Exclude /static/dashboard/ and /static/assets/ from line-limit guard ([370d5223](https://github.com/FaserF/repo-template/commit/370d5223))
- **workflows:** Include transitive script imports and support pull_request trigger ([972151ea](https://github.com/FaserF/repo-template/commit/972151ea))
- **preflight:** Honor [tool.mypy].exclude for explicit changed-file args ([3d02ef25](https://github.com/FaserF/repo-template/commit/3d02ef25))
- **agy-suite:** Include desktop module in discovery and skip binary image scans ([88d9b3e5](https://github.com/FaserF/repo-template/commit/88d9b3e5))
- **streaming,switch:** Add Windows streaming targets and keep audio stream open on pause/vol ([16862535](https://github.com/FaserF/repo-template/commit/16862535))

### 🔧 Maintenance

- **gates:** Sync check_encoding.py to faserf-agy-suite ([73ce1271](https://github.com/FaserF/repo-template/commit/73ce1271))

## 12.7.2 (2026-12-31)

### ✨ New Features

- **notify:** Fix AOD promoted live updates and add HumanDurationFormatter ([4dfa37c3](https://github.com/FaserF/repo-template/commit/4dfa37c3))

### 🐛 Bug Fixes

- **pwa-engine:** Harden auth WebView identity, Spotify POST relay, and ProfileStore isolation ([1c5a3838](https://github.com/FaserF/repo-template/commit/1c5a3838))

## 12.7.1 (2026-12-30)

### ✨ New Features

- **agy-suite:** Add cevlon log-audit area and hex trace-id dedup ([2123d447](https://github.com/FaserF/repo-template/commit/2123d447))

### 🐛 Bug Fixes

- **e2e:** Pre-init adb key and disable snapshot load for KVM emulator ([a18d9183](https://github.com/FaserF/repo-template/commit/a18d9183))
- **agy-suite:** Extract log_audit_parser, fix pino/tz/addon filters & fast docker tail ([3c40edd8](https://github.com/FaserF/repo-template/commit/3c40edd8))
- **agy-suite:** Detect URL token leaks, fix INFO level classification & markdown truncation notice ([fe3e59b8](https://github.com/FaserF/repo-template/commit/fe3e59b8))
- **ai-core:** Mark single-caller TTLLRUCache future exception retrieved ([0f09f967](https://github.com/FaserF/repo-template/commit/0f09f967))

## 12.7.0 (2026-12-30)

### ✨ New Features

- **android-packages:** Unify notification channel router, media parity, cast freshness & pixel-ai cache ([3b989aed](https://github.com/FaserF/repo-template/commit/3b989aed))
- **agy-suite:** Add cross-host live log audit mode (/log-audit) ([77c7c356](https://github.com/FaserF/repo-template/commit/77c7c356))
- **automation,notify:** Add Morphe Photos auto-rotate default and external DND echo guard ([2a2a8158](https://github.com/FaserF/repo-template/commit/2a2a8158), [95778720](https://github.com/FaserF/repo-template/commit/95778720))
- **tv,permissions,updater,control:** Auto-detect perms, TV changelog/control center, channel migrations, calendar allowlist ([42eb8255](https://github.com/FaserF/repo-template/commit/42eb8255))
- **ui,e2e:** Centralize jitter-safe touch blocker, pointer hygiene guard, and dynamic button crawlers ([cbca19d0](https://github.com/FaserF/repo-template/commit/cbca19d0))
- **wallpaper-style:** Exclude WhatsApp and Telegram packages by default ([7271d56c](https://github.com/FaserF/repo-template/commit/7271d56c))
- **autopilot:** Enforce target duration window, domain-strict rotation, and pre-start grill-me intake ([727e0daa](https://github.com/FaserF/repo-template/commit/727e0daa))
- **media-core,cinema-protocol-core:** Full library pagination & shared PlaybackGuardState ([bd9b6a7c](https://github.com/FaserF/repo-template/commit/bd9b6a7c))
- **shorts-core,pwa-engine-core:** Add Shorts/Reels/TikTok PWA services, mix planner, and cross-platform taste sync ([bceb643b](https://github.com/FaserF/repo-template/commit/bceb643b))
- **cast-core:** Add encrypted LAN PhoneStreamRelayServer ([de9b8e98](https://github.com/FaserF/repo-template/commit/de9b8e98))
- **media,designsystem:** Add pull-down host, luminance guard, swipe row, SponsorBlock scrubber & multi-source lyrics ([e27602f7](https://github.com/FaserF/repo-template/commit/e27602f7))
- **media-core:** Add direct Spotify/YTM clients, offline snapshot, offload safety, cache keying, smart shuffle and PCM crossfade ramp ([39ad2da8](https://github.com/FaserF/repo-template/commit/39ad2da8))
- **config-backup:** Add full-payload AES-256-GCM envelope and GitHub Secret Gist client ([30199463](https://github.com/FaserF/repo-template/commit/30199463))
- **media-core,pwa-engine:** Add MusicCredentialVault, FreeTierContentPolicy, PasskeyAuthTabLauncher & EmergencyMediaPwaHost ([eab506d2](https://github.com/FaserF/repo-template/commit/eab506d2))
- **wellbeing:** Unify calm-first v2 eye care, reminders, settings UI, and fix updater click-through ([806918ea](https://github.com/FaserF/repo-template/commit/806918ea))
- **logging,ha,android:** Centralize single-handler logging, typed errors, non-polling HA self-update, and R8 notify keep rules ([cfc436ad](https://github.com/FaserF/repo-template/commit/cfc436ad))
- **tv-channels,streaming:** Centralize plugin shelf channels, hide 3p previews by default, fix Disney+ 404 ([169cff02](https://github.com/FaserF/repo-template/commit/169cff02))
- **android:** Add cold-start snapshots, idle dim -15% policy, dpad guard, session memory & at-a-glance primitives ([65264f84](https://github.com/FaserF/repo-template/commit/65264f84))

### 🐛 Bug Fixes

- **faserf-agy-suite:** Add build tail/wait caps, worktree validation, word-boundary offload hints, CI/i18n gates & German aliases ([4113044e](https://github.com/FaserF/repo-template/commit/4113044e))
- **autopilot:** Isolate per-conversation sessions, exact task/timer wait tracking, and telemetry/compaction fixes ([3fcb5b60](https://github.com/FaserF/repo-template/commit/3fcb5b60))
- **autopilot:** Skip Stop hook continuation when conversationId mismatches session ([15b082c2](https://github.com/FaserF/repo-template/commit/15b082c2))
- **designsystem,notify:** Fix stale voice search state closure and default notification contentIntent ([4a1b0231](https://github.com/FaserF/repo-template/commit/4a1b0231))
- **media,designsystem,streaming:** YTM guest mode, opaque mini-player, single cast icon, scrim & hub proxy fallback ([ca2f4533](https://github.com/FaserF/repo-template/commit/ca2f4533))
- **designsystem:** Prevent Hero media card scroll shift and fix D-Pad button controls ([2590d0c9](https://github.com/FaserF/repo-template/commit/2590d0c9))

### ♻️ Code Improvements

- **hermes-virtual-apps:** Delegate Finance, Monitor, Knowledge & HA Automations to HA panels/PWAs ([42a840da](https://github.com/FaserF/repo-template/commit/42a840da))

### 🔧 Maintenance

- **deps:** Bump minimatch to 11.0.31 in frontend-template (CVE-2026-162207) ([08a89cf8](https://github.com/FaserF/repo-template/commit/08a89cf8))

## 12.6.10 (2026-12-30)

### ✨ New Features

- **pixel-ai,news:** Wire real ML Kit GenAI Prompt API (Gemini Nano), 24h cache, and local-first ArticleSummaryEngine ([6b2e82a7](https://github.com/FaserF/repo-template/commit/6b2e82a7))

### 🐛 Bug Fixes

- **updater-core:** Support multi-segment GitHub release tags in deriveJellyfinReleaseUrl ([1d05408e](https://github.com/FaserF/repo-template/commit/1d05408e))

## 12.6.9 (2026-12-30)

### 🐛 Bug Fixes

- **updater-core:** Exclude wear/automotive APKs and include Jellyfin assemblyGuid + HTTP error details ([b5e20926](https://github.com/FaserF/repo-template/commit/b5e20926))

## 12.6.8 (2026-12-30)

### ✨ New Features

- **media-core,cinema-protocol-core:** Full library pagination & shared PlaybackGuardState ([6f2ba389](https://github.com/FaserF/repo-template/commit/6f2ba389))
- **shorts-core,pwa-engine-core:** Add Shorts/Reels/TikTok PWA services, mix planner, and cross-platform taste sync ([b78fa429](https://github.com/FaserF/repo-template/commit/b78fa429))
- **cast-core:** Add encrypted LAN PhoneStreamRelayServer ([23bb6953](https://github.com/FaserF/repo-template/commit/23bb6953))

### 🐛 Bug Fixes

- **designsystem:** Localize FaserfDeepLinkPreviewModal strings (en/de) ([4bdcabd9](https://github.com/FaserF/repo-template/commit/4bdcabd9))
- **media,designsystem,streaming:** YTM guest mode, opaque mini-player, single cast icon, scrim & hub proxy fallback ([0a19c785](https://github.com/FaserF/repo-template/commit/0a19c785))
- **designsystem,notify:** Fix stale voice search state closure and default notification contentIntent ([e421e748](https://github.com/FaserF/repo-template/commit/e421e748))

## 12.6.7 (2026-12-29)

### ✨ New Features

- **media,designsystem:** Add MultiSourceLyricsClient and Wave-2 expressive media primitives ([a5e8eabb](https://github.com/FaserF/repo-template/commit/a5e8eabb))
- **media-core:** Add direct Spotify/YTM clients, offline snapshot, offload safety, cache keying, smart shuffle and PCM crossfade ramp ([ba71e01a](https://github.com/FaserF/repo-template/commit/ba71e01a))
- **config-backup:** Add full-payload AES-256-GCM envelope and GitHub Secret Gist client ([2ed7ff31](https://github.com/FaserF/repo-template/commit/2ed7ff31))
- **media-core,pwa-engine:** Add MusicCredentialVault, FreeTierContentPolicy, PasskeyAuthTabLauncher & EmergencyMediaPwaHost ([a4f3b6d0](https://github.com/FaserF/repo-template/commit/a4f3b6d0))

### 🐛 Bug Fixes

- **docker:** Include universal-search and ai-core in install_frontend_with_fallback.sh ([3be3d2aa](https://github.com/FaserF/repo-template/commit/3be3d2aa))

### 🔧 Maintenance

- **deps:** Update dependency org.mozilla:rhino to v1.7.15.1 [security] ([#75](https://github.com/FaserF/repo-template/issues/75)) ([4100616e](https://github.com/FaserF/repo-template/commit/4100616e))

## 12.6.6 (2026-12-29)

### ✨ New Features

- **media:** Centralize deep-link engine, stream auth/url policy, hero/chip UI, and freshness policy ([47b8179e](https://github.com/FaserF/repo-template/commit/47b8179e))
- **logging,ha,android:** Centralize single-handler logging, typed errors, non-polling HA self-update, and R8 notify keep rules ([16bace9e](https://github.com/FaserF/repo-template/commit/16bace9e))
- **wellbeing:** Unify calm-first v2 eye care, reminders, settings UI, and fix updater click-through ([056bae4d](https://github.com/FaserF/repo-template/commit/056bae4d))
- **tv-channels,streaming:** Centralize plugin shelf channels, hide 3p previews by default, fix Disney+ 404 ([395912a7](https://github.com/FaserF/repo-template/commit/395912a7))
- **android:** Add cold-start snapshots, idle dim -15% policy, dpad guard, session memory & at-a-glance primitives ([bb5b1c4c](https://github.com/FaserF/repo-template/commit/bb5b1c4c))
- **search:** Centralize Pixel-grade universal search and HA-style SearchPluginRegistry (v12.7.0) ([f40d8969](https://github.com/FaserF/repo-template/commit/f40d8969))
- **faserf-ctl:** Add multi-signal ADB UI crawler subcommand ([a6753051](https://github.com/FaserF/repo-template/commit/a6753051))
- **android:** Refined liquid glass, charset decoder, collapsing settings search, and trampoline-free notify actions ([f34465ec](https://github.com/FaserF/repo-template/commit/f34465ec))
- **android:** Centralize Shizuku/root auto-detection and show Auto-Grant feedback ([38bb6451](https://github.com/FaserF/repo-template/commit/38bb6451))

### 🐛 Bug Fixes

- **ha-templates:** Expose should_poll on zero-dep UpdateEntity fallback stub ([5d861815](https://github.com/FaserF/repo-template/commit/5d861815))
- **designsystem:** Prevent Hero media card scroll shift and fix D-Pad button controls ([56be40f3](https://github.com/FaserF/repo-template/commit/56be40f3))
- **build-runners:** Mount /repo-template rw for Gradle composite build outputs ([fa0e6e43](https://github.com/FaserF/repo-template/commit/fa0e6e43))
- **build-runners:** Mount GitHub workspaces ro and forward GitHub Packages auth into builders ([e03328fc](https://github.com/FaserF/repo-template/commit/e03328fc))

### 🔧 Maintenance

- **frontend-template:** Sync package-lock.json with universal-search workspace ([c6e0d2ac](https://github.com/FaserF/repo-template/commit/c6e0d2ac))
- **version:** Downgrade manual bump before automated release ([1c5225e0](https://github.com/FaserF/repo-template/commit/1c5225e0))
- **pages-template:** Sync @faserf/tokens lockfile to 12.6.5 ([fd5fb236](https://github.com/FaserF/repo-template/commit/fd5fb236))

## 12.6.5 (2026-12-29)

### 🐛 Bug Fixes

- **e2e:** Pin ANDROID_AVD_HOME for KVM TV emulator and sync 12.6.4 stamps ([fd27168d](https://github.com/FaserF/repo-template/commit/fd27168d))

## 12.6.4 (2026-12-29)

### 🐛 Bug Fixes

- **preflight:** Allow single space inside YAML braces in yamllint ([7c5efe9f](https://github.com/FaserF/repo-template/commit/7c5efe9f))
- **workflows,preflight:** Prefix reusable concurrency groups to prevent cross-job cancellation ([6f87f789](https://github.com/FaserF/repo-template/commit/6f87f789))

## 12.6.3 (2026-12-29)

### ✨ New Features

- **android:** Predictive back multi-layer peek, SDK 37.2, and Android 18 compat ([6486ed36](https://github.com/FaserF/repo-template/commit/6486ed36))

### 🐛 Bug Fixes

- **cast-core,preflight:** Make cast receivers Android-safe and block desktop JDK imports ([f9991582](https://github.com/FaserF/repo-template/commit/f9991582))
## 12.6.2 (2026-12-29)

### ✨ New Features

- **website-demo:** Replace JS studio simulators with fail-fast real-SPA mounting ([4ae33b36](https://github.com/FaserF/repo-template/commit/4ae33b36))

### 🔧 Maintenance

- **website-demo:** Remove leftover studio.css ([1cc4374a](https://github.com/FaserF/repo-template/commit/1cc4374a))
- **version:** Sync tokens, manifests, and 23 gate mirrors to 12.6.1 ([9ca564e6](https://github.com/FaserF/repo-template/commit/9ca564e6))

## 12.6.1 (2026-12-29)

### 🔄 CI / CD

- **ci:** Resolve env in setup-android-gradle step and narrow ast-hardening eval check ([00a3f5c4](https://github.com/FaserF/repo-template/commit/00a3f5c4))

## 12.6.0 (2026-12-29)

### ✨ New Features

- Centralize unified plugins/updates hub, 3-tier plugin settings SPI, and TV inline preview contracts ([dbce2c43](https://github.com/FaserF/repo-template/commit/dbce2c43))
- **cast,desktop:** Add native virtual-app cast router, YouTube TV code pairing, Win32/MPRIS bridges ([edd5e204](https://github.com/FaserF/repo-template/commit/edd5e204))
- **switch:** Build signed nx-hbloader forwarder NSP via hacBrewPack ([47c1e94e](https://github.com/FaserF/repo-template/commit/47c1e94e))
- **plugins:** Allow inline_preview facet and self-register scripts dir in validate_plugins.py ([e687e0cc](https://github.com/FaserF/repo-template/commit/e687e0cc))
- **switch:** Centralize Switch TV app, sysmodules, HUD overlay, tokens & credits ([36ed07e4](https://github.com/FaserF/repo-template/commit/36ed07e4))
- **media:** Port PixelMusic smart playlists, daily mix, duplicate finder, surround downmix, backup & wavy scrubber ([2c359e6a](https://github.com/FaserF/repo-template/commit/2c359e6a))
- **media:** Port Rhythm DSP, SignalPath, Camelot AutoMix, WordByWord lyrics & expressive UI ([57ef51f0](https://github.com/FaserF/repo-template/commit/57ef51f0))
- **media-ui:** Adaptive layouts, LIVE_TV kind, and explicit TV D-Pad focus graph ([9863c454](https://github.com/FaserF/repo-template/commit/9863c454))
- **motion:** Add cross-platform QoL micro-animation primitives and motion mode ([e770befa](https://github.com/FaserF/repo-template/commit/e770befa))
- **build-runners:** Add reusable Android/Jellyfin builder images, FIFO queue daemon & suite guardrails ([42a22b1f](https://github.com/FaserF/repo-template/commit/42a22b1f))
- **transit-core:** Add unified DBF + Bahn-Vorhersage AAR, Google Maps deep-links, and transit virtual app ([7b8b5a1c](https://github.com/FaserF/repo-template/commit/7b8b5a1c))
- **faserf-common:** Add cellular sleep, wake burst, AES-256-GCM MQTT crypto & cevlon/ prefix ([70e5b79d](https://github.com/FaserF/repo-template/commit/70e5b79d))
- **tv-ui,cast,shizuku,linux-tvos:** Add Google TV parity, zero-touch QR, Cast-Only Ambient, receivers & ShizukuProvider ([957538c7](https://github.com/FaserF/repo-template/commit/957538c7))
- **android:** Centralize Focus/DND engine, continuity state, OS driver & settings UI ([afe35bcc](https://github.com/FaserF/repo-template/commit/afe35bcc))
- **recommendations:** Upgrade cross-language Spec v2.1 parity across C#, Python, Kotlin, and TS ([17868595](https://github.com/FaserF/repo-template/commit/17868595))
- **recommendation-core:** Simplify evening preset labels and support anime alias ([d6175345](https://github.com/FaserF/repo-template/commit/d6175345))
- **designsystem,tv-remote:** Add adaptive media control profiles, multi-device pill, and vitals now_playing parsing ([e21be677](https://github.com/FaserF/repo-template/commit/e21be677))
- **fleet:** Add central fleet PR autopilot and AI scanner workflows ([8c173796](https://github.com/FaserF/repo-template/commit/8c173796))
- **notifications:** Upstream token styling, keyboard hold-to-dismiss, and native WebPush helpers ([57763e05](https://github.com/FaserF/repo-template/commit/57763e05))
- **android:** Add widget-ui & widget-glance AARs, auto-monochrome icons, direct RSS (12.6.0) ([d6964391](https://github.com/FaserF/repo-template/commit/d6964391))
- **media,cinema:** Add.strm/DirectStreamUrl/userId fallback, Revera 4-stage waterfall, InnerTubeAudioClient, and LrclibLyricsClient ([ea5f8984](https://github.com/FaserF/repo-template/commit/ea5f8984))
- **plugins:** Add deterministic quality scorer and system_component lifecycle validation ([d46b0d15](https://github.com/FaserF/repo-template/commit/d46b0d15))
- **addon-sdk:** Promote FastAPI app factory, Ingress middleware, SupervisorClient, WebSocketBus, and YouTube adapter ([2724b4da](https://github.com/FaserF/repo-template/commit/2724b4da))
- **centralization:** Add android-gradle action, desktop reusable workflow, plugin defaults, 16KB check, presets contract ([6da73771](https://github.com/FaserF/repo-template/commit/6da73771))

### 🐛 Bug Fixes

- **addon-sdk:** Guard fastapi WebSocket type import in ws_bus.py under TYPE_CHECKING ([a162c67f](https://github.com/FaserF/repo-template/commit/a162c67f))
- **update-core:** Pass installed_version as keyword arg to UpdateChecker.check ([4a70a6dd](https://github.com/FaserF/repo-template/commit/4a70a6dd))
- **gates:** Sync faserf-agy-suite gate mirrors after merging origin/main ([5022aa0d](https://github.com/FaserF/repo-template/commit/5022aa0d))
- **build-runners:** Mount sibling repo-template for android composite builds ([976c57bc](https://github.com/FaserF/repo-template/commit/976c57bc))
- **packaging-core:** Guard optional olefile import in MsiAnalyzer ([d9a9a94e](https://github.com/FaserF/repo-template/commit/d9a9a94e))
- **switch:** Define PACKED for libtesla on GCC 15/libnx and use ListItem headers ([e0fef685](https://github.com/FaserF/repo-template/commit/e0fef685))
- **switch:** Use TOPDIR for CONFIG_JSON inside sysmodule sub-make ([11719115](https://github.com/FaserF/repo-template/commit/11719115))
- **switch:** Use libnx lblGetBacklightSwitchStatus and spsm PutSleepState dispatch ([42f50121](https://github.com/FaserF/repo-template/commit/42f50121))
- **switch:** Link static portlibs via aarch64-none-elf-pkg-config with --start-group ([d6363237](https://github.com/FaserF/repo-template/commit/d6363237))
- **switch:** Match bold markdown credit format in test_attribution_notices ([a2754378](https://github.com/FaserF/repo-template/commit/a2754378))
- **switch:** Real libtesla HUD, QR PNG decode, Horizon font, uLaunch 1.2.7, auth audio & Hub parser fixes ([0df62bdf](https://github.com/FaserF/repo-template/commit/0df62bdf))
- **smart-music:** Salvage complete track objects from truncated OmniRoute JSON ([cb800973](https://github.com/FaserF/repo-template/commit/cb800973))
- **android-e2e:** Default TV KVM emulator to API 36 (android-34 has no x86_64 image) ([9418b8df](https://github.com/FaserF/repo-template/commit/9418b8df))
- **designsystem:** Derive media card placeholder icon from controlKind ([82325259](https://github.com/FaserF/repo-template/commit/82325259))
- **hooks:** Strip system dist-packages from PYTHONPATH in venv prepush gate ([c1c4a156](https://github.com/FaserF/repo-template/commit/c1c4a156))
- **android-e2e:** Prefer KVM android-tv emulator over phone Redroid for tv profile ([81caa1f0](https://github.com/FaserF/repo-template/commit/81caa1f0))
- **hooks:** Disable homeassistant pytest plugin on non-HA repos in prepush gate ([31930a22](https://github.com/FaserF/repo-template/commit/31930a22))
- **packaging-core:** Auto-resolve @odata.type in GraphIntuneClient.update_app ([63760c7a](https://github.com/FaserF/repo-template/commit/63760c7a))
- **packaging-core:** Always commit Azure BlockList & include @odata.type on fileEncryptionInfo ([f9ffb1ae](https://github.com/FaserF/repo-template/commit/f9ffb1ae))
- **packaging-core:** Use OData cast segment for Intune contentVersions & rollback failed app creates ([3d4ac91f](https://github.com/FaserF/repo-template/commit/3d4ac91f))
- **packaging-core:** Fix Graph Intune Win32/MSI upload polling, AI aliases, redirect cap & shell escaping ([d9c4f851](https://github.com/FaserF/repo-template/commit/d9c4f851))
- **recommendation-core:** Parse StreamHub PascalCase EveningFeed and WeeklyDigest payloads ([34b8727d](https://github.com/FaserF/repo-template/commit/34b8727d))
- **preflight:** Skip full-repo compose hardcoded scan when check_i18n is scoped via --paths ([5380b46f](https://github.com/FaserF/repo-template/commit/5380b46f), [ebde7bf1](https://github.com/FaserF/repo-template/commit/ebde7bf1))
- **preflight:** Scope pre-push i18n check to changed suites ([4c0212bc](https://github.com/FaserF/repo-template/commit/4c0212bc), [93f77b27](https://github.com/FaserF/repo-template/commit/93f77b27))
- **pwa-core:** Align coding_fleet and team_agora webRoute with virtual-subapps.v1 contract ([a3bf1873](https://github.com/FaserF/repo-template/commit/a3bf1873))
- **update:** Tighten version comparison, changelog filtering, backoff, and Jellyfin release URLs ([84c27be4](https://github.com/FaserF/repo-template/commit/84c27be4))
- **designsystem:** Align hero now-playing card glass, scrim, and focus styling with TV carousel ([29d31ff0](https://github.com/FaserF/repo-template/commit/29d31ff0))
- **android:** Preserve Shizuku API via consumer ProGuard and expand auto-grant commands ([b8c0be56](https://github.com/FaserF/repo-template/commit/b8c0be56))
- **preflight:** Honor noqa: privacy inline suppression in check_private_data.py ([635f259b](https://github.com/FaserF/repo-template/commit/635f259b), [ec90828b](https://github.com/FaserF/repo-template/commit/ec90828b))

### 🎨 UI / Translations

- **i18n:** Merge split strings*.xml files in _discover_xml_suites ([fa33821b](https://github.com/FaserF/repo-template/commit/fa33821b))

### 📚 Documentation

- **suite:** Document OpenWrt Tailnet LAN discovery fallback for offline mobile devices ([3f25edfa](https://github.com/FaserF/repo-template/commit/3f25edfa))

### ♻️ Code Improvements

- **media-core:** Rename waterfall constant to HYBRID_AUDIO_WATERFALL_ORDER for branding hygiene ([8a06de50](https://github.com/FaserF/repo-template/commit/8a06de50))

### 🔧 Maintenance

- **version:** Sync tokens, manifests, and 23 gate mirrors to 12.6.0 ([c8a70d2e](https://github.com/FaserF/repo-template/commit/c8a70d2e))
- **version:** Downgrade manual bump before automated release ([5d529274](https://github.com/FaserF/repo-template/commit/5d529274))
- **media-ui:** Remove redundant else and unnecessary safe calls in compose-designsystem ([6fec5e10](https://github.com/FaserF/repo-template/commit/6fec5e10))
- **suite:** Sync gate scripts with scripts/ SSoT ([df1077eb](https://github.com/FaserF/repo-template/commit/df1077eb))
## 12.5.6 (2026-12-28)

### ✨ New Features

- **faserf-common:** Add SeerrWallpaperDiagnostics and bounded retry policy for wallpaper carousel ([29df9a4b](https://github.com/FaserF/repo-template/commit/29df9a4b))

## 12.5.5 (2026-12-28)

### ✨ New Features

- **ha-ui:** Add busy progress banner, inline button spinner, and auto-dismiss toast timer ([5c32c42c](https://github.com/FaserF/repo-template/commit/5c32c42c))
- **gates:** Centralize tiered pre-commit/pre-push hooks, trailer CI skip, and config slimming ([b8d32f7d](https://github.com/FaserF/repo-template/commit/b8d32f7d))
- **android:** Add DirectPaletteBus/Sampler and light group member metadata ([e99d95a4](https://github.com/FaserF/repo-template/commit/e99d95a4))
- **scrum-core:** Add idea inbox capture, promote, and triage helpers ([da1a553a](https://github.com/FaserF/repo-template/commit/da1a553a))
- **scrum-core:** Add multi-DB postgres/mariadb/sqlite adapter with offline outbox ([3d0b1f52](https://github.com/FaserF/repo-template/commit/3d0b1f52))
- **security:** Add gitleaks PR diff gate, stack-aware strict checks, and csharp CodeQL autobuild ([7748b7c5](https://github.com/FaserF/repo-template/commit/7748b7c5))
- **ha-config:** Add redaction dummy auto-fill, beta hygiene gate, and zero-LLM docs sync ([c0b18274](https://github.com/FaserF/repo-template/commit/c0b18274))

### 🐛 Bug Fixes

- **agy-suite:** Add strict=True to zip() calls in check_docs_quality ([e742d09a](https://github.com/FaserF/repo-template/commit/e742d09a))
- **android-ui:** Opt in to ExperimentalComposeUiApi for focusProperties.exit ([bed8df31](https://github.com/FaserF/repo-template/commit/bed8df31))
- **android-ui:** Trap TV focus and absorb scrim clicks in modals and morph overlays ([20af7e58](https://github.com/FaserF/repo-template/commit/20af7e58))
- **windows-packaging:** Normalize SemVer prerelease suffixes for jpackage, Inno Setup, and MSIX ([19cc45ac](https://github.com/FaserF/repo-template/commit/19cc45ac))
- **gates:** Skip Android Gradle pre-push tasks when ANDROID_HOME/sdk.dir missing ([05cf9796](https://github.com/FaserF/repo-template/commit/05cf9796))
- **docs-quality:** Recognize dynamic store slugs and Starlight security routes ([8faf9301](https://github.com/FaserF/repo-template/commit/8faf9301))
- **quality-guards:** Exclude compiled /static/panel/ HA bundles from line limit ([41c5fa6f](https://github.com/FaserF/repo-template/commit/41c5fa6f))
- **gates:** Isolate pytest invocations per test root to prevent sys.path shadowing ([ec2bba79](https://github.com/FaserF/repo-template/commit/ec2bba79))
- **android:** Filter DE idle/helper appliance alerts and enrich SmartFeed context ([7e4f915d](https://github.com/FaserF/repo-template/commit/7e4f915d))
- **security:** Mark sha1 non-security and skip noisy bandit B108/B608 rules ([226ce528](https://github.com/FaserF/repo-template/commit/226ce528))
- **ci,suite:** Use --base for private-data guard and add scripts sys.path ([1c1525d3](https://github.com/FaserF/repo-template/commit/1c1525d3))
- **security:** Skip test dirs in strict_security_scanner secret check ([234e231a](https://github.com/FaserF/repo-template/commit/234e231a))
- **security:** Tune strict scanner bandit skips and add push/dispatch to codeql ([5f8ab12b](https://github.com/FaserF/repo-template/commit/5f8ab12b))
- **security:** Remediate CodeQL alerts ([c290f2cd](https://github.com/FaserF/repo-template/commit/c290f2cd))
- **agy-suite:** Remove /answer compact fallback, abort on timeout, restrict auto-compact to active autopilot ([cdd8aab2](https://github.com/FaserF/repo-template/commit/cdd8aab2))
- **versioning:** Align bump guard, dev-bump staging, and v12 template_ref defaults ([b05d9265](https://github.com/FaserF/repo-template/commit/b05d9265))
- **notify:** Unify wellbeing break card, drop static 100% progress bar, fix PendingIntent overflow ([a6360b42](https://github.com/FaserF/repo-template/commit/a6360b42))
- **update,notify:** Deduplicate Update entity names, guard HACS manifests, normalize Jellyfin plugin labels ([c358e18b](https://github.com/FaserF/repo-template/commit/c358e18b))
- **notify-android:** Prevent overlays from stealing focus on phone or when suppressed ([62bff2aa](https://github.com/FaserF/repo-template/commit/62bff2aa))
- **autopilot:** Do not auto-restart stopped session from stale PreInvocation prompt ([000711f1](https://github.com/FaserF/repo-template/commit/000711f1))
- **agy-suite:** Prevent /autopilot resume from resurrecting stopped sessions on mid-turn continuations ([#69](https://github.com/FaserF/repo-template/issues/69)) ([f01b8cdb](https://github.com/FaserF/repo-template/commit/f01b8cdb))

### 📚 Documentation

- **standard:** Add companion add-on integration cross-linking convention ([77cca743](https://github.com/FaserF/repo-template/commit/77cca743))

### 🔧 Maintenance

- **hygiene:** Eliminate silent except: pass and tag abstract dispatch stub ([f3fb25fd](https://github.com/FaserF/repo-template/commit/f3fb25fd))
- **fleet:** Ignore archived NexScore and fix ruff I001 in manifest guard test ([61441c2c](https://github.com/FaserF/repo-template/commit/61441c2c))
- **versioning:** Stamp v12 template_ref defaults across workflows without regex backtracking ([07698ec4](https://github.com/FaserF/repo-template/commit/07698ec4))
- **version:** Sync version stamps and generated design tokens to 12.5.3 ([#70](https://github.com/FaserF/repo-template/issues/70)) ([63dd5c42](https://github.com/FaserF/repo-template/commit/63dd5c42))

## 12.5.4 (2026-12-28)

### ✨ New Features

- **ha-ui:** Add busy progress banner, inline button spinner, and auto-dismiss toast timer ([5c32c42c](https://github.com/FaserF/repo-template/commit/5c32c42c))
- **gates:** Centralize tiered pre-commit/pre-push hooks, trailer CI skip, and config slimming ([b8d32f7d](https://github.com/FaserF/repo-template/commit/b8d32f7d))
- **android:** Add DirectPaletteBus/Sampler and light group member metadata ([e99d95a4](https://github.com/FaserF/repo-template/commit/e99d95a4))
- **scrum-core:** Add idea inbox capture, promote, and triage helpers ([da1a553a](https://github.com/FaserF/repo-template/commit/da1a553a))
- **scrum-core:** Add multi-DB postgres/mariadb/sqlite adapter with offline outbox ([3d0b1f52](https://github.com/FaserF/repo-template/commit/3d0b1f52))
- **security:** Add gitleaks PR diff gate, stack-aware strict checks, and csharp CodeQL autobuild ([7748b7c5](https://github.com/FaserF/repo-template/commit/7748b7c5))
- **ha-config:** Add redaction dummy auto-fill, beta hygiene gate, and zero-LLM docs sync ([c0b18274](https://github.com/FaserF/repo-template/commit/c0b18274))

### 🐛 Bug Fixes

- **android-ui:** Opt in to ExperimentalComposeUiApi for focusProperties.exit ([bed8df31](https://github.com/FaserF/repo-template/commit/bed8df31))
- **android-ui:** Trap TV focus and absorb scrim clicks in modals and morph overlays ([20af7e58](https://github.com/FaserF/repo-template/commit/20af7e58))
- **windows-packaging:** Normalize SemVer prerelease suffixes for jpackage, Inno Setup, and MSIX ([19cc45ac](https://github.com/FaserF/repo-template/commit/19cc45ac))
- **gates:** Skip Android Gradle pre-push tasks when ANDROID_HOME/sdk.dir missing ([05cf9796](https://github.com/FaserF/repo-template/commit/05cf9796))
- **docs-quality:** Recognize dynamic store slugs and Starlight security routes ([8faf9301](https://github.com/FaserF/repo-template/commit/8faf9301))
- **quality-guards:** Exclude compiled /static/panel/ HA bundles from line limit ([41c5fa6f](https://github.com/FaserF/repo-template/commit/41c5fa6f))
- **gates:** Isolate pytest invocations per test root to prevent sys.path shadowing ([ec2bba79](https://github.com/FaserF/repo-template/commit/ec2bba79))
- **android:** Filter DE idle/helper appliance alerts and enrich SmartFeed context ([7e4f915d](https://github.com/FaserF/repo-template/commit/7e4f915d))
- **security:** Mark sha1 non-security and skip noisy bandit B108/B608 rules ([226ce528](https://github.com/FaserF/repo-template/commit/226ce528))
- **ci,suite:** Use --base for private-data guard and add scripts sys.path ([1c1525d3](https://github.com/FaserF/repo-template/commit/1c1525d3))
- **security:** Skip test dirs in strict_security_scanner secret check ([234e231a](https://github.com/FaserF/repo-template/commit/234e231a))
- **security:** Tune strict scanner bandit skips and add push/dispatch to codeql ([5f8ab12b](https://github.com/FaserF/repo-template/commit/5f8ab12b))
- **security:** Remediate CodeQL alerts ([c290f2cd](https://github.com/FaserF/repo-template/commit/c290f2cd))
- **agy-suite:** Remove /answer compact fallback, abort on timeout, restrict auto-compact to active autopilot ([cdd8aab2](https://github.com/FaserF/repo-template/commit/cdd8aab2))
- **versioning:** Align bump guard, dev-bump staging, and v12 template_ref defaults ([b05d9265](https://github.com/FaserF/repo-template/commit/b05d9265))
- **notify:** Unify wellbeing break card, drop static 100% progress bar, fix PendingIntent overflow ([a6360b42](https://github.com/FaserF/repo-template/commit/a6360b42))
- **update,notify:** Deduplicate Update entity names, guard HACS manifests, normalize Jellyfin plugin labels ([c358e18b](https://github.com/FaserF/repo-template/commit/c358e18b))
- **notify-android:** Prevent overlays from stealing focus on phone or when suppressed ([62bff2aa](https://github.com/FaserF/repo-template/commit/62bff2aa))
- **autopilot:** Do not auto-restart stopped session from stale PreInvocation prompt ([000711f1](https://github.com/FaserF/repo-template/commit/000711f1))
- **agy-suite:** Prevent /autopilot resume from resurrecting stopped sessions on mid-turn continuations ([#69](https://github.com/FaserF/repo-template/issues/69)) ([f01b8cdb](https://github.com/FaserF/repo-template/commit/f01b8cdb))

### 📚 Documentation

- **standard:** Add companion add-on integration cross-linking convention ([77cca743](https://github.com/FaserF/repo-template/commit/77cca743))

### 🔧 Maintenance

- **hygiene:** Eliminate silent except: pass and tag abstract dispatch stub ([f3fb25fd](https://github.com/FaserF/repo-template/commit/f3fb25fd))
- **fleet:** Ignore archived NexScore and fix ruff I001 in manifest guard test ([61441c2c](https://github.com/FaserF/repo-template/commit/61441c2c))
- **versioning:** Stamp v12 template_ref defaults across workflows without regex backtracking ([07698ec4](https://github.com/FaserF/repo-template/commit/07698ec4))
- **version:** Sync version stamps and generated design tokens to 12.5.3 ([#70](https://github.com/FaserF/repo-template/issues/70)) ([63dd5c42](https://github.com/FaserF/repo-template/commit/63dd5c42))

## 12.5.3 (2026-12-28)

### ✨ New Features

- **ui,wallpaper:** Centralize music-only lockscreen policy, smart widget chrome, and adaptive QR/auth dialogs ([a2ebeb2c](https://github.com/FaserF/repo-template/commit/a2ebeb2c))
- **updater:** Centralize cross-platform update core/UI and fix Beta fallback asset bug ([93ab6ec8](https://github.com/FaserF/repo-template/commit/93ab6ec8))
- **media,ui:** Add MediaSessionRetentionPolicy, FaserfHeroNowPlayingCard, and fix search pill trailing clicks ([3f7cf4dc](https://github.com/FaserF/repo-template/commit/3f7cf4dc))

### 🐛 Bug Fixes

- **tokens,ui:** Align design tokens to 12.5.2 and portal DeviceAuthDialog ([56a553e2](https://github.com/FaserF/repo-template/commit/56a553e2))
- **autopilot:** Restore shutil/subprocess mock seams and pass origin --repo to gh ([041fe861](https://github.com/FaserF/repo-template/commit/041fe861))
- **agy-suite:** Fall back to MCPHub agy-fleet Scrum tools and ignore.quotanap/ ([07c53f26](https://github.com/FaserF/repo-template/commit/07c53f26))
- **agy-suite:** Harden vendor_shared import path and resolve agy binary outside cron PATH ([6fef4278](https://github.com/FaserF/repo-template/commit/6fef4278))

### ♻️ Code Improvements

- **line-limit:** Split reporter.py and autopilot_compact.py under 500 lines ([19dbe8e3](https://github.com/FaserF/repo-template/commit/19dbe8e3))

### 📌 Release Note
- Publish desktop-updater-core and MCPHub Scrum fallback

## 12.5.2 (2026-12-28)

### ✨ New Features

- **agy-suite:** Detect unauthed gh plugin shim in doctor and nudge release preflight ([2d71825e](https://github.com/FaserF/repo-template/commit/2d71825e))
- **backup:** Add centralized faserf-backup package with dual-replica keep-N mirror, DR guard, and TelDrive CLI ([26fbae30](https://github.com/FaserF/repo-template/commit/26fbae30))

### 🐛 Bug Fixes

- **updater-core:** Enrich Atom fallback releases via expanded_assets on 403 rate limits ([43cf79c6](https://github.com/FaserF/repo-template/commit/43cf79c6))
- **faserf-backup:** Exclude sidecar suffixes from file_pattern matching ([69fcc4c4](https://github.com/FaserF/repo-template/commit/69fcc4c4))
- **agy-suite:** Fix headless active/compact/answer APIs, reconcile unrecorded waves, and enforce deployed CLI path ([61ea35af](https://github.com/FaserF/repo-template/commit/61ea35af))
- **scrum-core,agy-suite:** Harden transactions, /autopilot wave loop, CodeQL, MD001, and tests ([#67](https://github.com/FaserF/repo-template/issues/67)) ([63de71c6](https://github.com/FaserF/repo-template/commit/63de71c6))
- **agy-suite:** Add hybrid /compact, 15m debounce, focus-first discovery, quota cache, timer cooldown, and CLI help ([883d98fd](https://github.com/FaserF/repo-template/commit/883d98fd))
- **agy-suite:** Make /autopilot stop hook fast-path, fix area csv parsing, preserve cached quota, prune scan walk ([2b5d6b06](https://github.com/FaserF/repo-template/commit/2b5d6b06))

### 🔧 Maintenance

- **deps:** Update dependency habluetooth to v10 ([#55](https://github.com/FaserF/repo-template/issues/55)) ([f8dba623](https://github.com/FaserF/repo-template/commit/f8dba623))
- **fleet:** Auto-register newly discovered HA integrations ([#63](https://github.com/FaserF/repo-template/issues/63)) ([c8a4ffeb](https://github.com/FaserF/repo-template/commit/c8a4ffeb))
- **deps:** Update plugin org.jetbrains.kotlin.jvm to v2.5.0 ([#60](https://github.com/FaserF/repo-template/issues/60)) ([8fda4169](https://github.com/FaserF/repo-template/commit/8fda4169))
- **version:** Downgrade manual bump before automated release ([ebae7e16](https://github.com/FaserF/repo-template/commit/ebae7e16))
- **deps:** Lock file maintenance ([#66](https://github.com/FaserF/repo-template/issues/66)) ([9b1da7af](https://github.com/FaserF/repo-template/commit/9b1da7af))

## 12.5.1 (2026-12-28)

### ✨ New Features

- **agy-suite:** Add unified /autopilot telemetry, stats, and UI integration ([555ac54a](https://github.com/FaserF/repo-template/commit/555ac54a))
- **search:** Centralize cross-platform search engine, HA Assist, context learning, Pixel AI & predictive peek ([49ce39cb](https://github.com/FaserF/repo-template/commit/49ce39cb))
- **agy-suite,docs:** Add area deep-focus, security-guidance checks, CLI fix, and OSS docs ([a883e88e](https://github.com/FaserF/repo-template/commit/a883e88e))
- **agy-suite,scrum-core:** Add /autopilot, /quota-burn, proposal approval, and headless auto-compact ([ce1e9e66](https://github.com/FaserF/repo-template/commit/ce1e9e66))
- **website,astro-ui:** Centralize multi-device demo studio, dynamic docs, and mobile glass fixes ([6d6b6afa](https://github.com/FaserF/repo-template/commit/6d6b6afa))
- **android,hub-core:** Centralize ambilight-core, faserf-common, video-engine, and faserf-hub-core ([6e3da7c6](https://github.com/FaserF/repo-template/commit/6e3da7c6))

### 🐛 Bug Fixes

- **tokens:** Regenerate ui-core tokens.generated.ts to resolve drift ([005d848f](https://github.com/FaserF/repo-template/commit/005d848f))
- **agy-suite:** Stop session_start wipe loop, compact skip false-ok, 0-wave A score, and Infisical aliases ([afb10412](https://github.com/FaserF/repo-template/commit/afb10412))
- **ci,i18n:** Pre-install sibling python deps and localize hermes-virtual-apps Compose strings ([4a92e20d](https://github.com/FaserF/repo-template/commit/4a92e20d))
- **agy-suite:** Log skipped exceptions and use pytest.raises in orchestrator tests ([5288926e](https://github.com/FaserF/repo-template/commit/5288926e))
- **agy-suite:** Skip python docstrings and self-scanners in security-guidance ([ecb98883](https://github.com/FaserF/repo-template/commit/ecb98883))
- **agy-suite:** Resolve system gh, keep /autopilot pivoting until done, skip disabled dirs ([f77e322f](https://github.com/FaserF/repo-template/commit/f77e322f))
- **ci,tests:** Resolve 12 pre-existing repo-template test failures and sync v12.5.0 tokens ([df95de64](https://github.com/FaserF/repo-template/commit/df95de64))

### 🔧 Maintenance

- **deps:** Update dependency types-python-dateutil to v2.9.0.20261223 ([#46](https://github.com/FaserF/repo-template/issues/46)) ([83523ee9](https://github.com/FaserF/repo-template/commit/83523ee9))
- **deps:** Lock file maintenance ([#64](https://github.com/FaserF/repo-template/issues/64)) ([021b035c](https://github.com/FaserF/repo-template/commit/021b035c))
- **deps:** Update dependency types-pyyaml to v6.0.12.20261226 ([#47](https://github.com/FaserF/repo-template/issues/47)) ([4fc7592f](https://github.com/FaserF/repo-template/commit/4fc7592f))
- **deps:** Lock file maintenance ([#62](https://github.com/FaserF/repo-template/issues/62)) ([0ec1d8f6](https://github.com/FaserF/repo-template/commit/0ec1d8f6))

## 12.5.0 (2026-12-28)

### ✨ New Features

- **android,addon-sdk:** Add profiles-core, weather-core, phone-link-core, tv-studio contract, account_sync, and 69-slug catalog ([6f22487e](https://github.com/FaserF/repo-template/commit/6f22487e))
- **plugins,update-core:** Introduce Plugin Standard v2.1, HA-style Store UI, Tier 1 catalog, and HA update parity ([cfd0a726](https://github.com/FaserF/repo-template/commit/cfd0a726))
- **scrum,labels,reporters:** Add faserf-scrum-core, canonical 5-axis labels, deep links, and Scrum target support ([1b941f39](https://github.com/FaserF/repo-template/commit/1b941f39))
- **docs,plugins:** Add setup/hardware standards, plugin doc validation, and catalog generator ([5e3d9c4c](https://github.com/FaserF/repo-template/commit/5e3d9c4c))
- **logging,issues,android,tvos:** Unify Sentinel-grade GitHub reporting, Device Flow, Cusm logging, notification guard, and hdmi-watch hardening ([2dda1a0d](https://github.com/FaserF/repo-template/commit/2dda1a0d))

### 🐛 Bug Fixes

- **addon-sdk,android:** Export Scrum discovery helpers in __all__ and point AGORA_KANBAN to /api/scrum/tasks ([6de47dca](https://github.com/FaserF/repo-template/commit/6de47dca))
- **faserf-addon-sdk:** Drop postponed annotations so FastAPI injects Request properly ([dc9b4d82](https://github.com/FaserF/repo-template/commit/dc9b4d82))

### 🔧 Maintenance

- **agy-suite:** Sync vendor_shared/reporter.py with shared/issue-reporter ([e212f23f](https://github.com/FaserF/repo-template/commit/e212f23f))
- **deps:** Lock file maintenance ([#61](https://github.com/FaserF/repo-template/issues/61)) ([0e50a260](https://github.com/FaserF/repo-template/commit/0e50a260))
- **deps:** Update dependency @vitejs/plugin-react to v6.4.0 ([#52](https://github.com/FaserF/repo-template/issues/52)) ([f685cc87](https://github.com/FaserF/repo-template/commit/f685cc87))
- **deps:** Update dependency ajv to v8.21.0 ([#49](https://github.com/FaserF/repo-template/issues/49)) ([9602b548](https://github.com/FaserF/repo-template/commit/9602b548))
- **deps:** Update dependency vite to v8.4.6 ([#48](https://github.com/FaserF/repo-template/issues/48)) ([cd3137e3](https://github.com/FaserF/repo-template/commit/cd3137e3))
- **deps:** Lock file maintenance ([#57](https://github.com/FaserF/repo-template/issues/57)) ([ee9111ac](https://github.com/FaserF/repo-template/commit/ee9111ac))
- **deps:** Update dependency domutils to v4.1.2 ([#59](https://github.com/FaserF/repo-template/issues/59)) ([9054b403](https://github.com/FaserF/repo-template/commit/9054b403))
- **deps:** Update dependency androidx.annotation:annotation to v1.11.0 ([#53](https://github.com/FaserF/repo-template/issues/53)) ([7ea249c4](https://github.com/FaserF/repo-template/commit/7ea249c4))
- **deps:** Update dependency vite to v8.4.6 ([#44](https://github.com/FaserF/repo-template/issues/44)) ([5c6d6301](https://github.com/FaserF/repo-template/commit/5c6d6301))
- **deps:** Update plugin org.jetbrains.kotlin.plugin.compose to v2.5.0 ([#51](https://github.com/FaserF/repo-template/issues/51)) ([0542b132](https://github.com/FaserF/repo-template/commit/0542b132))
- **deps:** Update dependency globals to v17.15.1 ([#45](https://github.com/FaserF/repo-template/issues/45)) ([fd4bad1c](https://github.com/FaserF/repo-template/commit/fd4bad1c))
## 12.4.2 (2026-12-28)

> [!CAUTION]
> **This release contains breaking changes. Please review before updating.**
>
> - ****update-core:** Replace flat source keys with hierarchical SourceSpec registry** ([266d17f6](https://github.com/FaserF/repo-template/commit/266d17f6))

### ✨ New Features

- **designsystem,addon-ui:** Centralize two-stage iOS-style scroll-fading bottom bars ([b8fef759](https://github.com/FaserF/repo-template/commit/b8fef759))
- **renovate,release:** Default to floating major tags and major-only FaserF Renovate updates ([b3583345](https://github.com/FaserF/repo-template/commit/b3583345))
- **android:** Swipeable update sheet, structured changelog stats, TV top bar, voice search, Jellyfin 12.4 auth & fuzzy synonyms ([74f4fcbd](https://github.com/FaserF/repo-template/commit/74f4fcbd))
- **changelog:** Add --since/--until, --user-facing, BREAKING CHANGE, and --output/--prepend ([a41fac77](https://github.com/FaserF/repo-template/commit/a41fac77))
- **ha:** Centralize local/edge/stable add-on discovery, ECO001 code scan, and duplicate tooltip check ([33476318](https://github.com/FaserF/repo-template/commit/33476318))
- **ha-mcp:** Enforce canonical mcp_core/mcp_server_base vendoring and sync helper ([43915f80](https://github.com/FaserF/repo-template/commit/43915f80))
- **scrum:** Add sentinel dispatch guards, project-sync workflow, and faserf-agy-suite Scrum bridge ([e69544f9](https://github.com/FaserF/repo-template/commit/e69544f9))
- **update-core:** Replace flat source keys with hierarchical SourceSpec registry ([266d17f6](https://github.com/FaserF/repo-template/commit/266d17f6))
- **ha-templates:** Add device_identity, RouterPeerBridge, auto-naming, and addon lifecycle helpers ([b978b6f9](https://github.com/FaserF/repo-template/commit/b978b6f9))
- **update-core:** Add webhook SSoT spec, zero-API cache ingest, and stale-fallback helpers ([d4761b2a](https://github.com/FaserF/repo-template/commit/d4761b2a))
- **agy-suite:** Gate account_switched Telegram webhook cards to urgent/last-account ([80c6d1b5](https://github.com/FaserF/repo-template/commit/80c6d1b5))
- **faserf-ctl:** Add --target cevlon Companion HTTP transport ([f0e16363](https://github.com/FaserF/repo-template/commit/f0e16363))
- Switch launcher MCP client, smart catalog, and virtual-android seeding to cevlon ([6d1c0004](https://github.com/FaserF/repo-template/commit/6d1c0004))
- Centralize smarthome-launcher MCP client, smart catalog, and optimizer ([dbc7ba58](https://github.com/FaserF/repo-template/commit/dbc7ba58))
- **updater-core:** Add CustomSourceType.PLAY and deduplicate Aurora lookup ([9207e95b](https://github.com/FaserF/repo-template/commit/9207e95b))
- **update-core:** Add system_updates labels/advisory/changelog and github_release_sync fallback ([8cf55836](https://github.com/FaserF/repo-template/commit/8cf55836))
- **check:** Flag manual update boilerplate in update release_notes ([aee137ba](https://github.com/FaserF/repo-template/commit/aee137ba))
- **updater:** Add centralized Jellyfin plugin and server update provider ([7966e195](https://github.com/FaserF/repo-template/commit/7966e195))
- **ha-templates:** Add update-policy-spec, backup_base, and Marketplace-parity self_update ([695a5c43](https://github.com/FaserF/repo-template/commit/695a5c43))
- **android-packages:** Universal multi-store fallback, morphe detection, and permission routing ([c3c15c66](https://github.com/FaserF/repo-template/commit/c3c15c66))

### 🐛 Bug Fixes

- **desktop-packages:** Align kotlin.jvm 2.4.21 with compose plugin ([cb4c4fad](https://github.com/FaserF/repo-template/commit/cb4c4fad))
- **ci,mini-os-kernel:** Sort switch-ulaunch test imports and update catalog slug count to 59 ([7358216d](https://github.com/FaserF/repo-template/commit/7358216d))
- **security:** Override css-what & domutils across templates (36 Dependabot alerts) ([9e064c1b](https://github.com/FaserF/repo-template/commit/9e064c1b))
- **security,ci:** Harden Renovate & strict scanner and resolve CodeQL findings ([1d67c499](https://github.com/FaserF/repo-template/commit/1d67c499))
- **ha:** Exclude integration-hidden HA entities and fix WS registry refresh routing ([77ba2e59](https://github.com/FaserF/repo-template/commit/77ba2e59))
- **desktop-shell-core:** Fix Win32 system tray context menu, foreground activation, and system autostart detection ([7e9f1e14](https://github.com/FaserF/repo-template/commit/7e9f1e14))
- **compose-designsystem:** Use LocalConfiguration locale in FaserfVoiceSearchController ([b484c819](https://github.com/FaserF/repo-template/commit/b484c819))
- **tvos:** Avoid set -e exit 3 in hdmi-watch when tv service is inactive ([3dfefdd6](https://github.com/FaserF/repo-template/commit/3dfefdd6))
- **tvos:** Install debian-archive-keyring and create journald.conf.d before writing ([ee7da837](https://github.com/FaserF/repo-template/commit/ee7da837))
- **tvos,switch:** Avoid sudo -E env drop and set cross LD for devkitA64 ([ea5c97ce](https://github.com/FaserF/repo-template/commit/ea5c97ce))
- **dockerfile-hygiene:** Resolve COPY sources relative to Dockerfile parent dir ([15c16136](https://github.com/FaserF/repo-template/commit/15c16136))
- **agy-suite:** Flush stdout before exit to handle BrokenPipeError cleanly on Python 3.14 ([6b19621f](https://github.com/FaserF/repo-template/commit/6b19621f))
- **ha-templates:** Make device_identity.py standalone without entity_base import ([82253358](https://github.com/FaserF/repo-template/commit/82253358))
- **notify:** Prevent orphaned empty group summary notifications ([e7921873](https://github.com/FaserF/repo-template/commit/e7921873))
- **security:** Guard atom XML against DTD/entity and annotate bandit nosec B104/B314 ([b86f546d](https://github.com/FaserF/repo-template/commit/b86f546d))
- **security:** Bump default template_ref to bandit -q JSON fix ([3124516e](https://github.com/FaserF/repo-template/commit/3124516e))
- **security:** Pass -q to bandit and slice stdout from first JSON brace ([d546c57d](https://github.com/FaserF/repo-template/commit/d546c57d))
- **security:** Pin default template_ref to commit with --disable-pip strict scanner ([cfc76316](https://github.com/FaserF/repo-template/commit/cfc76316))
- **gates:** Exclude /static/dashboard/ dist bundles from line-limit check ([4df06ce2](https://github.com/FaserF/repo-template/commit/4df06ce2))
- **security:** Default template_ref to v12.4.1 for strict_security_scanner ([51ad8cd5](https://github.com/FaserF/repo-template/commit/51ad8cd5))
- **updater-core:** Update JellyfinUpdateProviderTest to assert dataJson ([2f1bcb50](https://github.com/FaserF/repo-template/commit/2f1bcb50))
- **ha-templates:** Align UpdateEntityFeature BACKUP=8 PROGRESS=4 stub with HA Core ([1e76f1b4](https://github.com/FaserF/repo-template/commit/1e76f1b4))
- **updater-core:** Pass dataJson String to PluginUpdateActionResult in JellyfinUpdateProvider ([0278fc2a](https://github.com/FaserF/repo-template/commit/0278fc2a))
- **fleet-sync:** Emit faserf-update-core wheel alongside faserf-ha-templates ([413ad3c3](https://github.com/FaserF/repo-template/commit/413ad3c3))
- **security:** Use --disable-pip and catch timeout in strict pip-audit check ([8dbad2b2](https://github.com/FaserF/repo-template/commit/8dbad2b2))

### ♻️ Code Improvements

- **agy-suite:** Prune superpowers duplicates and add opt-in mcp-builder/pict-test-designer ([eebb9098](https://github.com/FaserF/repo-template/commit/eebb9098))

### 🔧 Maintenance

- **deps:** Update plugin org.jetbrains.kotlin.jvm to v2.5.0 ([#50](https://github.com/FaserF/repo-template/issues/50)) ([15424453](https://github.com/FaserF/repo-template/commit/15424453))
- **deps:** Update dependency @astrojs/starlight to v0.43.4 ([#58](https://github.com/FaserF/repo-template/issues/58)) ([f8f5a5d3](https://github.com/FaserF/repo-template/commit/f8f5a5d3))
- **deps:** Update dependency marked to v18 ([#56](https://github.com/FaserF/repo-template/issues/56)) ([58a4050b](https://github.com/FaserF/repo-template/commit/58a4050b))
- **ignore:** Optimize .gitignore and add canonical .dockerignore templates ([9add4cb1](https://github.com/FaserF/repo-template/commit/9add4cb1))

## 12.3.0 (2026-12-27)

### ✨ New Features

- **android-packages:** Centralize pure-JVM Jarvis cores, 13-connector factory, and native Hermes virtual apps ([b045c55f](https://github.com/FaserF/repo-template/commit/b045c55f))
- **ui-ux:** Unify v12.3 4-tab/4-settings design system, OLED tokens & brand-clean shells ([664d4b0e](https://github.com/FaserF/repo-template/commit/664d4b0e))
- **template,nexscore,tvos:** Sync Linux TV OS, NexScore couch multiplayer, and virtual-apps ([8be28e65](https://github.com/FaserF/repo-template/commit/8be28e65))
- **nexscore:** Centralize 29-game engine, couch HMAC QR multiplayer, career Elo, and core virtual app ([79546fd5](https://github.com/FaserF/repo-template/commit/79546fd5))
- **faserf-agy-suite:** Add dual-runtime Hermes plugin, unified quota/approvals & AegisBot bridge ([211ef4b7](https://github.com/FaserF/repo-template/commit/211ef4b7), [66b5a64b](https://github.com/FaserF/repo-template/commit/66b5a64b))
- **agy-core:** Add fleet triage, pending question, step, and swarm models/RPC ([dd54db15](https://github.com/FaserF/repo-template/commit/dd54db15), [13450a8f](https://github.com/FaserF/repo-template/commit/13450a8f))
- **website:** Generalize centralized store engine for HA ecosystem and plugins ([28ad65f4](https://github.com/FaserF/repo-template/commit/28ad65f4))

### 🐛 Bug Fixes

- **tokens:** Keep faserf-tokens.json single-line in version_stamp ([47c77404](https://github.com/FaserF/repo-template/commit/47c77404))
- **notify-android,agy-suite:** Align channel count test to 24 and fix C405 set literal ([7f946603](https://github.com/FaserF/repo-template/commit/7f946603))
- **ci,tokens:** Align subapp catalog test to 24 apps, sync generated tokens, and align release min_coverage ([07db0b0a](https://github.com/FaserF/repo-template/commit/07db0b0a))
- **repo-template:** Align NexScore defaultEnabled and purge retired Shop Studio/GameSeerr remnants ([dd59fc20](https://github.com/FaserF/repo-template/commit/dd59fc20))
- **hermes-virtual-apps:** Render GAMER_HEADSET and GRANDMASTER_CROWN in ZeroGMascotView ([c754101e](https://github.com/FaserF/repo-template/commit/c754101e))
- **hermes-domain-core:** Add sequence suffix to enqueueMutation id to prevent same-ms outbox collisions ([2994623f](https://github.com/FaserF/repo-template/commit/2994623f))
- **hermes-virtual-apps:** Align HermesVirtualAppId count to 11 and gated entries ([fda75a33](https://github.com/FaserF/repo-template/commit/fda75a33))
- **hermes-virtual-apps,docs:** Drop stale endpoint assertions and stamp docs_media_validators ([efde2faf](https://github.com/FaserF/repo-template/commit/efde2faf))
- **hermes-virtual-apps,docs:** Handle new MascotHat entries and align version stamp ([2fde8ac8](https://github.com/FaserF/repo-template/commit/2fde8ac8))
- **virtual-apps-core:** Align coreAliasApps test count to 14 ([ec761ee5](https://github.com/FaserF/repo-template/commit/ec761ee5))
- **updater-core:** Compile glob wildcards instead of replacing inside Pattern.quote ([add48cf7](https://github.com/FaserF/repo-template/commit/add48cf7))
- **mini-os-kernel:** Fall back to URI authority when host contains underscore ([9521b364](https://github.com/FaserF/repo-template/commit/9521b364))
- **android-packages:** Expose HA live helpers across module boundary and complete VirtualAppRegistry ([e264d22f](https://github.com/FaserF/repo-template/commit/e264d22f))
- **notify-core:** Use JUnit assertions in NotificationSurfacePolicyTest ([6af88d87](https://github.com/FaserF/repo-template/commit/6af88d87))
- **automation-core:** Move permission health models to automation-core, fix codec calls, and exclude virtual-subapps.v1.json ([ee86f6b9](https://github.com/FaserF/repo-template/commit/ee86f6b9))
- **prepush:** Skip gradle compile when no JDK is available and fall back to sh gradlew ([eefebd28](https://github.com/FaserF/repo-template/commit/eefebd28))
- **faserf-agy-suite:** Match Hermes handler factory signature & watcher startup loop ([11df1187](https://github.com/FaserF/repo-template/commit/11df1187), [5bed511f](https://github.com/FaserF/repo-template/commit/5bed511f))
- **agy-suite:** Optimize fswarm routing, optimizer gate, logging & telemetry stats ([61548edc](https://github.com/FaserF/repo-template/commit/61548edc), [25ff75b5](https://github.com/FaserF/repo-template/commit/25ff75b5))

### ⚡ Performance

- **tv:** Add tier-aware backdrop motion properties and skip TV skeleton clock observers ([d15f1fce](https://github.com/FaserF/repo-template/commit/d15f1fce))

### 📚 Documentation

- **docs:** Allow /my universal app-link route for .website.yml repos ([c5712db0](https://github.com/FaserF/repo-template/commit/c5712db0))
- **docs:** Enforce link, media, embed, format, and content gates across workflows ([63f6296d](https://github.com/FaserF/repo-template/commit/63f6296d))
- **docs:** Match GitHub anchor double-hyphen slug and ignore link URLs in prose checks ([2bb6d328](https://github.com/FaserF/repo-template/commit/2bb6d328))
- **docs:** Enforce unified README/docs quality standard, fix badges and clean auto-renderer ([f45cc860](https://github.com/FaserF/repo-template/commit/f45cc860))

### 🔧 Maintenance

- **version:** Downgrade manual bump before automated release ([1d7b938b](https://github.com/FaserF/repo-template/commit/1d7b938b))
- **tokens:** Sync version_stamp and generated design tokens to 12.3.0 ([87950525](https://github.com/FaserF/repo-template/commit/87950525))
## 12.0.4 (2026-12-26)

### 🔧 Maintenance

- **tokens:** Regenerate design tokens for v12.0.3 ([b56896db](https://github.com/FaserF/repo-template/commit/b56896db))

### 🔄 CI / CD

- **release:** Fall back from npm ci to npm install for HA frontend build (match reusable-ci-core) ([e32bb595](https://github.com/FaserF/repo-template/commit/e32bb595))

## 12.0.3 (2026-12-26)

### 🔄 CI / CD

- **ci:** Retry curl 503s with --retry-all-errors and run container E2E Playwright in --mode spa ([fb683011](https://github.com/FaserF/repo-template/commit/fb683011))
- **ci:** Add centralized ci_affected_gradle.py and reusable-change-filter.yml ([78524edf](https://github.com/FaserF/repo-template/commit/78524edf))

## 12.0.2 (2026-12-26)

### ✨ New Features

- **android:** Add ContinueArtworkResolver, TvChannelDisplayRules, subtle continuity badge & logo-ready smart feed card ([c5283da7](https://github.com/FaserF/repo-template/commit/c5283da7))
- **cinema-protocol:** Add StreamHub cache status & playback events API ([51f14081](https://github.com/FaserF/repo-template/commit/51f14081))
- **jellyfin:** Align plugin API contracts, add shared YouTube adapter SSoT, fix CI hatchling ([19adbc87](https://github.com/FaserF/repo-template/commit/19adbc87))
- **search:** Centralize CUSM scorer, n-gram vector learning, and dell_build helper ([6b0de71f](https://github.com/FaserF/repo-template/commit/6b0de71f))

### 🐛 Bug Fixes

- **ci,tokens:** Stamp v12.0.2, compact tokens JSON, fix Wave2MusicParityTest & skip backend health probe on container_e2e ([85a428fa](https://github.com/FaserF/repo-template/commit/85a428fa))
- **agy-suite:** Fall back to focus-ring-light token when accent contrast < 4.5:1 ([49119046](https://github.com/FaserF/repo-template/commit/49119046))
- **pages-template:** Ensure WCAG AA+ contrast on active theme segmented buttons ([82a2d6d2](https://github.com/FaserF/repo-template/commit/82a2d6d2))
- **agy-suite:** Strip empty enum values, cap pre-invocation timeout, drop unsupported CLI surface key ([ae9d4548](https://github.com/FaserF/repo-template/commit/ae9d4548))

### 🎨 UI / Translations

- **tokens:** Compact faserf-tokens.json to <= 500 lines ([91c396cf](https://github.com/FaserF/repo-template/commit/91c396cf))

### 🔧 Maintenance

- **version:** Downgrade manual bump before automated release ([0122291d](https://github.com/FaserF/repo-template/commit/0122291d), [2983b16e](https://github.com/FaserF/repo-template/commit/2983b16e))
## 12.0.1 (2026-12-26)

### ✨ New Features

- **jellyfin:** Align plugin API contracts, add shared YouTube adapter SSoT, fix CI hatchling ([19adbc87](https://github.com/FaserF/repo-template/commit/19adbc87))
- **search:** Centralize CUSM scorer, n-gram vector learning, and dell_build helper ([6b0de71f](https://github.com/FaserF/repo-template/commit/6b0de71f))

### 🐛 Bug Fixes

- **pages-template:** Ensure WCAG AA+ contrast on active theme segmented buttons ([82a2d6d2](https://github.com/FaserF/repo-template/commit/82a2d6d2))
- **agy-suite:** Strip empty enum values, cap pre-invocation timeout, drop unsupported CLI surface key ([ae9d4548](https://github.com/FaserF/repo-template/commit/ae9d4548))

### 🔧 Maintenance

- **version:** Downgrade manual bump before automated release ([2983b16e](https://github.com/FaserF/repo-template/commit/2983b16e))

## 11.1.0 (2026-12-25)

### ✨ New Features

- **android:** Unify 30-permission matrix, App Updated delta modal, and Morphe/Revera update modal ([b709afd](https://github.com/FaserF/repo-template/commit/b709afd))
- **settings,github,sound:** Centralize GitHub gateway, calming soundscapes, 5-pillar settings, focused about, and default-hidden updates ([ded1137](https://github.com/FaserF/repo-template/commit/ded1137))
- **agy-suite:** Delegate omniroute_client to faserf-ai-core with TTL cache ([de6410d](https://github.com/FaserF/repo-template/commit/de6410d))
- **ai,recommendations:** Centralize OmniRoute spec v1.0, recommendation spec v2.0, and shared SDKs (11.1.0) ([53dfc1e](https://github.com/FaserF/repo-template/commit/53dfc1e))

### 🐛 Bug Fixes

- **faserf-ai-core:** Tolerate mock HTTP responses without status attribute ([5c879e3](https://github.com/FaserF/repo-template/commit/5c879e3))

### 🎨 UI / Translations

- **faserf-ai-core:** Sort imports in test_omniroute_and_recommendations.py ([f2dad9e](https://github.com/FaserF/repo-template/commit/f2dad9e))

### 📚 Documentation

- **docs:** Fix relative agy-suite link in PYTHON_AND_GO_SDKS.md and bump index.md to v11 ([4916745](https://github.com/FaserF/repo-template/commit/4916745))

### 🔧 Maintenance

- **frontend-template:** Sync package-lock.json for @faserf/ai-core@11.1.0 ([c85afdb](https://github.com/FaserF/repo-template/commit/c85afdb))
## 11.0.0 (2026-12-25)

### ✨ New Features

- **android,tv,pixel:** Add Pixel 10 Pro Tensor G5, Android 18->17 QPR3 backports and Google TV 11-16 engine ([9c1da3e](https://github.com/FaserF/repo-template/commit/9c1da3e))
- **v11:** Add capability bridge schema/compiler, fleet_sync v11 codemods and Renovate rules ([92c11fa](https://github.com/FaserF/repo-template/commit/92c11fa))
- **web-ui:** Add v11 view transitions, spring drag sheets, scroll timelines and TokenMotionStudio ([bdc0828](https://github.com/FaserF/repo-template/commit/bdc0828))
- **automation-core:** Add BootOrWakeIdle trigger and TV idle music preset ([e4c8ab7](https://github.com/FaserF/repo-template/commit/e4c8ab7))
- **tokens:** Unify v11.0.0 SSoT, physical springs, OLED zero-blur and :design-tokens ([5ced07b](https://github.com/FaserF/repo-template/commit/5ced07b))
- **agy-suite:** Add telemetry ledger, stats engine, CLI, MCP and UI analytics ([72413d5](https://github.com/FaserF/repo-template/commit/72413d5))
- **android-packages,frontend:** Add clean-room cinema, video, media-core, v10 shell and routine primitives ([b34cd6f](https://github.com/FaserF/repo-template/commit/b34cd6f))

### 🐛 Bug Fixes

- **ci,release:** Sync README v11, add packages/*/src to pythonpath, and link local @faserf/* workspaces in CI ([9f73755](https://github.com/FaserF/repo-template/commit/9f73755))
- **tests,scaffold:** Clear v11 verification regressions in scaffold_lib and tests ([8e633f9](https://github.com/FaserF/repo-template/commit/8e633f9))
- **agy-suite:** Add AGX stall guard, tune Hermes timeout, prevent bogus chain tuning ([b1a2422](https://github.com/FaserF/repo-template/commit/b1a2422))
- **agy-suite:** Harden log locking, MCP arg validation, fast-fail & transcript stats ([a9239a3](https://github.com/FaserF/repo-template/commit/a9239a3))
- **update-core:** Default cache to lazy loading and offload download file I/O from event loop ([307312e](https://github.com/FaserF/repo-template/commit/307312e))
- **ui-contract:** Avoid false-positive literal undefined match on prose changelog pages ([068275f](https://github.com/FaserF/repo-template/commit/068275f))
- **ha-ui:** Prevent mobile .ha-nav-strip dock overflow with min-width: 0 ([5491a26](https://github.com/FaserF/repo-template/commit/5491a26))

### ♻️ Code Improvements

- **android-packages:** Complete v11 modularization, LoadAck & internal PhonePrimaryTabs ([2e5a130](https://github.com/FaserF/repo-template/commit/2e5a130))
- **v11:** Unify repo-config, SDK supersets, scripts and CI workflows ([da89bc9](https://github.com/FaserF/repo-template/commit/da89bc9))

### 🔧 Maintenance

- **version:** Downgrade manual bump before automated release ([69e1586](https://github.com/FaserF/repo-template/commit/69e1586))

## 10.2.0 (2026-12-25)

### ✨ New Features

- **frontend-template:** Fix mojibake, add v10.2 charts/popover/disclosure/badge/pwa-preset & lit tsconfig ([e7d74eb](https://github.com/FaserF/repo-template/commit/e7d74eb))
- **repo-template:** Mandate proactive swarm-review/fswarm, add shared ha-ui utilities, fix audit context and tighten AGX budget ([90f6d79](https://github.com/FaserF/repo-template/commit/90f6d79))
- **repo-template:** Tighten AGX audit budget, add shared ha-ui utilities, detect hashed panel classes and clean proactive rule ([67274d9](https://github.com/FaserF/repo-template/commit/67274d9))
- **agy-core,virtual-apps:** Add hub/paseo bridge, obsidian-glass icons & unified antigravity routing ([238c94c](https://github.com/FaserF/repo-template/commit/238c94c))
- **faserf-agy-suite:** Add AGX chat model ladder with timeout cancel & rolling backend_health telemetry ([8efd187](https://github.com/FaserF/repo-template/commit/8efd187))
- **updater-ui:** Unify 3-tab floating glass Updater Hub with timeline changelog & animated progress stages ([0c3884a](https://github.com/FaserF/repo-template/commit/0c3884a))
- **updater,notify:** Add ChangelogParser, EMA speed/ETA, safety/local-network guards, API 36 live updates & 3-step perms ([5543dfb](https://github.com/FaserF/repo-template/commit/5543dfb))
- **designsystem:** Add Haze 2.3.0 floating glass bars, expressive transitions, wavy progress & predictive back ([923c15d](https://github.com/FaserF/repo-template/commit/923c15d))
- **faserf-agy-suite:** Add deterministic post-review grounding verifier & block raw RAG dumps on code audits ([6f0a44c](https://github.com/FaserF/repo-template/commit/6f0a44c))
- **faserf-agy-suite:** Add 5-backend fswarm routing (incl. AGX), official swarm parity, quality guard & monorepo review context ([ef15cfe](https://github.com/FaserF/repo-template/commit/ef15cfe))
- **android:** Add unified virtual app/media shells, 24 layered adaptive icons, Google Clock & vault UI ([c431f51](https://github.com/FaserF/repo-template/commit/c431f51))
- **automation-core:** Add weekday bedtime, deep saver, dual-sim, url vpn & confirmation gate ([994c033](https://github.com/FaserF/repo-template/commit/994c033))
- **automation-core:** Add alarm clock trigger, doorbell chime, network wait & smart presets ([d08918d](https://github.com/FaserF/repo-template/commit/d08918d))
- **updater-ui:** Add showTopBar and otaHeaderContent slot for Settings embedding ([8daec38](https://github.com/FaserF/repo-template/commit/8daec38))
- **notify,ecosystem:** Centralize 5-group NotificationRegistry, RichNotificationDispatcher & Android18PlatformCompat ([4839002](https://github.com/FaserF/repo-template/commit/4839002))
- **automation-core:** Expand Tasker 1:1 variables, control flow, XML codec, full persistence & permissions ([a9e1c28](https://github.com/FaserF/repo-template/commit/a9e1c28))
- **virtual-android:** Add lxcfs resource reporting (#943) and Android 16 on amd64 ([f332ea8](https://github.com/FaserF/repo-template/commit/f332ea8))
- **agy-suite:** Add Official Swarm UI plan.json writer, screenshot timeline, and v1.4.2 primitives ([4e590fe](https://github.com/FaserF/repo-template/commit/4e590fe))

### 🐛 Bug Fixes

- **fswarm:** Eliminate mcphub 2x timeout retry, add cooldown CB, throttle omniroute & stay <=500L ([8353419](https://github.com/FaserF/repo-template/commit/8353419))
- **fswarm:** Eliminate flaky timeouts with cooldown, semaphore, retry, omniroute-first audits and isolated tests ([5054d5b](https://github.com/FaserF/repo-template/commit/5054d5b))
- **faserf-agy-suite:** Health-aware routing, fast-fail CB, Lit UI scan, BrokenPipe guard & rich audit context ([63b4eeb](https://github.com/FaserF/repo-template/commit/63b4eeb))
- **faserf-agy-suite:** Parallelize mcp_server, add wall-clock budgets and prioritize omniroute for docs/security audits ([84668be](https://github.com/FaserF/repo-template/commit/84668be))
- **settings-ui:** Resolve active navStack frame and choice dialog live from schema ([bc50cce](https://github.com/FaserF/repo-template/commit/bc50cce))
- **updater-core:** Normalize String.compareTo result to -1..1 in VersionPrecedence ([16d896c](https://github.com/FaserF/repo-template/commit/16d896c))
- **updater-core:** Treat _variant/-latest suffixes as incomparable tags in VersionPrecedence ([e7b0c63](https://github.com/FaserF/repo-template/commit/e7b0c63))
- **updater-core:** Replace deprecated createTempDir with Files.createTempDirectory for Kotlin 2.4 ([8a680c6](https://github.com/FaserF/repo-template/commit/8a680c6))
- **faserf-agy-suite:** Align AGX model ladder with helium alias, fail fast on error previews, fix unset model ([91f4039](https://github.com/FaserF/repo-template/commit/91f4039))
- **compose-designsystem:** Expose compose-bom as api for material3 consumers ([a3c3c05](https://github.com/FaserF/repo-template/commit/a3c3c05))
- **updater-core:** Handle nullable VersionPrecedence.compare in isIgnored ([59d675c](https://github.com/FaserF/repo-template/commit/59d675c))
- **notify-android:** Use Field.isAccessible instead of Java 9 trySetAccessible on Android ([70f6f16](https://github.com/FaserF/repo-template/commit/70f6f16))
- **android:** Pin material-icons-extended:1.7.8 explicitly for Compose BOM 2026.12.00 ([9c5988e](https://github.com/FaserF/repo-template/commit/9c5988e))
- **updater-core:** Construct LocalNetworkGuard test IPs from bytes to satisfy private-data guard ([1edf6dd](https://github.com/FaserF/repo-template/commit/1edf6dd))
- **faserf-agy-suite:** Emit standalone gradlew -p desktop command when desktop has settings.gradle.kts ([2417f37](https://github.com/FaserF/repo-template/commit/2417f37))
- **faserf-agy-suite:** Reject async dispatch receipts, map security/docs hermes profiles, tighten ro-audit routing ([8889923](https://github.com/FaserF/repo-template/commit/8889923))
- **faserf-agy-suite:** Do not trigger hardware approval gate on read-only audits or grounded repo text ([3edbf88](https://github.com/FaserF/repo-template/commit/3edbf88))
- **update-client:** Treat _variant/-latest suffixes as incomparable tags ([b986a38](https://github.com/FaserF/repo-template/commit/b986a38))
- **release,conformance:** Align bash mutable tags, declare monorepo_release_scope __version__, refresh frontend lockfiles ([efce3fb](https://github.com/FaserF/repo-template/commit/efce3fb))
- **update,release:** Harden UpdateChecker kwargs, suppress self_update with Marketplace, extend version precedence & default workflows to v10 ([d29c47f](https://github.com/FaserF/repo-template/commit/d29c47f))

### 📚 Documentation

- **faserf-agy-suite:** Make hybrid /fswarm the default rule for non-trivial tasks ([4861ed1](https://github.com/FaserF/repo-template/commit/4861ed1))

### 🔧 Maintenance

- **renovate:** Track redroid Android 15-18 major updates and compose.yaml files ([d5cb577](https://github.com/FaserF/repo-template/commit/d5cb577))

## 10.1.1 (2026-12-25)

### ✨ New Features

- **release,windows:** Add legacy app auto-uninstall, idempotent post-dev-bump & Renovate wheel fix ([e90baf2](https://github.com/FaserF/repo-template/commit/e90baf2))
- **agy-suite:** Hybrid-first /swarm-review v1.4.1, SSH alias auto-match, and CLI mcphub parity ([b4e3910](https://github.com/FaserF/repo-template/commit/b4e3910))
- **ui,docs:** Polish a11y/motion/UX, sync 7+2 docs, and fix Linux AGENTS.md rename ([fa0eb46](https://github.com/FaserF/repo-template/commit/fa0eb46))
- **agy-suite:** Add modular /swarm-review, /fswarm fixes, and opt-out repo_scaffold (v1.4.0) ([36cbde5](https://github.com/FaserF/repo-template/commit/36cbde5))
- **integration-core:** Add universal HA Ingress and entity-mapped app engine ([5cada22](https://github.com/FaserF/repo-template/commit/5cada22))
- **integration-core:** Add modular 18-app companion registry ([339fa1d](https://github.com/FaserF/repo-template/commit/339fa1d))
- **pwa-engine:** Add universal native Android PWA runtime package ([1485221](https://github.com/FaserF/repo-template/commit/1485221))
- **agy-suite:** Harden SSH timeouts, fallback transports, and tar sync (v1.3.3) ([9497674](https://github.com/FaserF/repo-template/commit/9497674))
- **desktop:** Track DesktopSecretStore.kt in desktop-windows-core ([c5c5001](https://github.com/FaserF/repo-template/commit/c5c5001))
- **android-packages:** Add issue-reporter-core, Pixel 18 expressive settings-ui, Tellyscope tv-remote-core and icon sizing ([0356e9c](https://github.com/FaserF/repo-template/commit/0356e9c))
- **desktop:** Add testTag support to FaserfNavItem and sidebar toggle ([0484769](https://github.com/FaserF/repo-template/commit/0484769))
- **desktop:** Add desktop-shell-core (JDK 25/FFM) and desktop icon generator ([db59a84](https://github.com/FaserF/repo-template/commit/db59a84))
- **agy-suite:** Integrate unified repo-template logging and opt-in GitHub issue reporter ([a264506](https://github.com/FaserF/repo-template/commit/a264506))
- **issue-reporter:** Add centralized opt-in Python and TS reporter SDK ([1eec2ed](https://github.com/FaserF/repo-template/commit/1eec2ed))
- **agy-suite:** Unify AGY plugins, @faserf/tokens UI, /fswarm, OIDC CIMD, and AGENTS.md sync ([74f06cf](https://github.com/FaserF/repo-template/commit/74f06cf))
- **renovate,ci:** Track virtual-android/faserf-ctl in Renovate and publish all JVM android-packages ([0f31c0b](https://github.com/FaserF/repo-template/commit/0f31c0b))
- **virtual-android,ci:** Add prebuilt virtual-android Docker stack, provisioning script, and GHCR build workflow ([b37e3e8](https://github.com/FaserF/repo-template/commit/b37e3e8))

### 🐛 Bug Fixes

- **docs,lint:** Fix markdownlint formatting and agy-suite Pages H1/logo ([54570a1](https://github.com/FaserF/repo-template/commit/54570a1))
- **agy-suite:** Address final-reviewer blockers and harden MCPHub selftest ([9ce2a88](https://github.com/FaserF/repo-template/commit/9ce2a88))
- **ci,sec:** Pin workflow actions, scrub disabled skills, and expand suite tests ([2bd448c](https://github.com/FaserF/repo-template/commit/2bd448c))
- **agy-suite:** Harden concurrency, timeouts, caching, and CLI parity ([67853f5](https://github.com/FaserF/repo-template/commit/67853f5))
- **faserf-ctl:** Transparently unwrap spilled JSON responses in ControlClient ([4154254](https://github.com/FaserF/repo-template/commit/4154254))
- **desktop:** Stack header logo above toggle chevron when sidebar is collapsed ([978e791](https://github.com/FaserF/repo-template/commit/978e791))
- **scripts:** Declare __version__ in vector_drawable_raster.py ([d4c8e36](https://github.com/FaserF/repo-template/commit/d4c8e36))
- **updater-core:** Auto-detect form factor and primary ABI in UpdateWorker ([7c12706](https://github.com/FaserF/repo-template/commit/7c12706))
- **updater-core:** Match ABI aliases, add SHA256SUMS fallback, and bypass manual cooldown ([90cb57d](https://github.com/FaserF/repo-template/commit/90cb57d))
- **agy-suite:** Surface Paseo MCPHub isError instead of masking with REST 401 ([eece354](https://github.com/FaserF/repo-template/commit/eece354))
- **agy-suite:** Repair /fswarm backends, MCP 64-char limit, and branded UI loader ([78494b6](https://github.com/FaserF/repo-template/commit/78494b6))
- **ci,lint,media-core:** Repair agy-suite tests, LrcCodec gap detection, vendored line-limit exclusions, and workflow checks ([c375942](https://github.com/FaserF/repo-template/commit/c375942))
- **agy-suite:** Use MCP initialize in doctor probe for Streamable HTTP MCPHub ([4e96748](https://github.com/FaserF/repo-template/commit/4e96748))
- **faserf-ctl:** Match route coverage case-insensitively ([34696ae](https://github.com/FaserF/repo-template/commit/34696ae))
- **e2e:** Ignore buttons inside horizontal overflow scrollers for clipping check ([2005d8a](https://github.com/FaserF/repo-template/commit/2005d8a))
- **website:** Preserve WebSocket readyState constants on MockWebSocket ([74ea0b8](https://github.com/FaserF/repo-template/commit/74ea0b8))

### 📚 Documentation

- **docs:** Use markdown image syntax so Astro bundles agy-suite logo ([5f759f4](https://github.com/FaserF/repo-template/commit/5f759f4))
- **docs:** Fix markdownlint spacing and inline code span ([cb43e83](https://github.com/FaserF/repo-template/commit/cb43e83))
- **readme:** Sync managed docs index with repo-config ([c526366](https://github.com/FaserF/repo-template/commit/c526366))

### ♻️ Code Improvements

- **agy-suite:** Remove hardcoded hosts/profiles and make /fswarm fully configurable (v1.3.2) ([69172a2](https://github.com/FaserF/repo-template/commit/69172a2))

### 🔧 Maintenance

- Merge origin/main into v1.4.0 preserving SSH UI controls and SHA pins ([73e5984](https://github.com/FaserF/repo-template/commit/73e5984))
- **agy-suite:** Remove consolidated legacy faserf-agy-memory and faserf-agy-offload files ([51f00a7](https://github.com/FaserF/repo-template/commit/51f00a7))
- **e2e:** Include first failing DOM selector in Axe violation output ([dbfa7c7](https://github.com/FaserF/repo-template/commit/dbfa7c7))
- **renovate:** Add missing comma in .github/renovate.json ([37f3749](https://github.com/FaserF/repo-template/commit/37f3749))

## 10.1.0 (2026-12-24)

### ✨ New Features

- **app-control-core:** Add pure Kotlin/JVM `de.faserf:app-control-core` module (`ControlRequest`/`ControlResponse` codec, `ControlRegistry`, `ControlTarget`, `ControlDispatcher`, JUnit suite) and wire into Maven publishing.
- **faserf-ctl:** Add Python 3.14+ `faserf-ctl` package with Desktop loopback HTTP and Android ADB broadcast transports, YAML E2E flow runner (`run`), JUnit XML output, and manifest `coverage` reporter.
- **ci:** Add `reusable-desktop-e2e.yml` (Windows silent install/control/uninstall + Linux `xvfb-run` Compose UI tests) and upgrade `reusable-android-e2e.yml` with `ctl_flows_dir` and uniform containerized `redroid/redroid:15.0.0_64only-latest` Virtual Android support.
- **docs:** Add `docs/app-control.md` and `docs/references/` guides for app control protocol, CLI, and E2E CI workflows.

## 9.2.1 (2026-12-24)

> [!CAUTION]
> **This release contains breaking changes. Please review before updating.**
>
> - ****astro-ui:** V9.0.0 Linear/Vercel hairline tokens, preload font, no popup banner, collapsible demo bar, clipping E2E gates** ([3ffd714](https://github.com/FaserF/repo-template/commit/3ffd714))

### ✨ New Features

- **scripts:** Add fast parallel fleet rollout and batch CI watcher ([#41](https://github.com/FaserF/repo-template/issues/41)) ([7138f8a](https://github.com/FaserF/repo-template/commit/7138f8a))
- **notify,sdk:** Unified notification envelope, autopilot, web push & Android notify SDKs (v9.2.0) ([#40](https://github.com/FaserF/repo-template/issues/40)) ([0ddf652](https://github.com/FaserF/repo-template/commit/0ddf652))
- **android-packages:** Centralize media wallpaper policy, auto-dimming, and rich weather/calendar formatters ([d3f4008](https://github.com/FaserF/repo-template/commit/d3f4008))
- **ui,transit:** Centralize liquid glass primitives, location-aware transit & live integration engine, and compose UI hygiene gate ([fb3e0d9](https://github.com/FaserF/repo-template/commit/fb3e0d9))
- **website,docs,fleet-sync:** Ship v10 flagship site, playground, docs, and fleet centralization ([51870dd](https://github.com/FaserF/repo-template/commit/51870dd))
- **api:** Add reusable resilient API client, gh CLI wrapper, and standards ([d377dfb](https://github.com/FaserF/repo-template/commit/d377dfb))
- **wallpaper-style:** Add unified Material You tonal engine & wallpaper catalog ([639a791](https://github.com/FaserF/repo-template/commit/639a791))
- **app-store-core:** Add SemVer-aware isNewerVersion helper and tests ([201b5e4](https://github.com/FaserF/repo-template/commit/201b5e4))
- **cast-core:** Add continuity, trust zone policy, DLNA/SSDP, Google Cast session, and handoff models ([1820dcf](https://github.com/FaserF/repo-template/commit/1820dcf))
- **templates:** Migrate scaffold, showcase, pages, website, morphe-portal & e2e to v10.0.0 ([f16b343](https://github.com/FaserF/repo-template/commit/f16b343))
- **android:** Add FaserfTheme, unify faserfFocus, tokenize glass/TV shells, and adapt updater UI ([d0d4798](https://github.com/FaserF/repo-template/commit/d0d4798))
- **tokens:** Unify v10.0.0 DTCG SSoT, alpha-composited WCAG tests, and AGY themes ([a0b6620](https://github.com/FaserF/repo-template/commit/a0b6620))
- **auth:** Centralize dual-OIDC helpers and mobile-first SsoLoginScreen ([1670480](https://github.com/FaserF/repo-template/commit/1670480))
- **plugin-core,virtual-apps:** Add Rhino JS sandbox, E2EE fleet sync engine & hub virtual apps ([dcf0a91](https://github.com/FaserF/repo-template/commit/dcf0a91))
- **android-packages:** Add streaming, messaging, app-store, google-home, and recommendation cores ([e121def](https://github.com/FaserF/repo-template/commit/e121def))
- **android-packages:** Bump to 9.1.0 with launcher primitives, icon renderer, protocol & bridge fixes ([1dfa82e](https://github.com/FaserF/repo-template/commit/1dfa82e))
- **astro-ui:** V9.0.1 opaque bottom dock/navbar, form-grid CSS, demo auto-dark sync, rAF spotlight ([a766545](https://github.com/FaserF/repo-template/commit/a766545))
- **astro-ui:** V9.0.0 Linear/Vercel hairline tokens, preload font, no popup banner, collapsible demo bar, clipping E2E gates ([3ffd714](https://github.com/FaserF/repo-template/commit/3ffd714))
- **agy,plugin-core:** Add de.faserf:agy-core, Zero-G mascot/Tamagotchi UI, smart suggestions & plugin dependencies ([c844b61](https://github.com/FaserF/repo-template/commit/c844b61))
- **fleet-sync:** Trigger deploy_docs on release published instead of push ([6942a9c](https://github.com/FaserF/repo-template/commit/6942a9c))
- **sdk,ha-templates,ci:** Add A2A core, hardware probe, smart router, supervisor base, Hassio CIDR auth, and fix reusable AI solver ([76b8fe8](https://github.com/FaserF/repo-template/commit/76b8fe8))
- **android-packages:** Add spatial morphing, custom-DPI engine, universal Google Cast handoff & inline video preview ([7ad4b42](https://github.com/FaserF/repo-template/commit/7ad4b42))
- **website-wave2:** Add faserf-demo-runtime, deep ref extractor, demo verifier, and custom-domain README links ([ec14877](https://github.com/FaserF/repo-template/commit/ec14877))
- **ai-core:** Add shared runtime modes and outbound policy evaluator ([d588cf2](https://github.com/FaserF/repo-template/commit/d588cf2))
- **android-packages:** Pixel 11 Pro category settings, Google TV Streamer primitives, OOBE wizard & adaptive OTA UI ([c48846e](https://github.com/FaserF/repo-template/commit/c48846e))
- **website:** Upgrade @faserf/astro-ui 8.10.0, add website-template and reusable-website.yml ([883ed5e](https://github.com/FaserF/repo-template/commit/883ed5e))
- **ai-core:** Add faserf-ai-core, Bot API 9.x notify base, ThreadChatWorkspace, and 10-topic chat DTOs ([b6fd709](https://github.com/FaserF/repo-template/commit/b6fd709))
- **github-api:** Centralize GitHub API client with optional token and HA Sentinel proxy ([6973735](https://github.com/FaserF/repo-template/commit/6973735))
- **github:** Centralize cached, rate-limit-aware GitHub API clients ([#38](https://github.com/FaserF/repo-template/issues/38)) ([466a49b](https://github.com/FaserF/repo-template/commit/466a49b))
- **android-packages:** Wire plugin-core and FaserfDeepLink.Store for v8.8.0 ([b38a27e](https://github.com/FaserF/repo-template/commit/b38a27e))

### 🐛 Bug Fixes

- **ci,a11y,pages,style:** Format Python files, fix HaMockStudio warn contrast, fallback sponsorUrl in Footer ([26f0dae](https://github.com/FaserF/repo-template/commit/26f0dae))
- **website,ci,docs:** Build @faserf workspaces for demo, set showcase base_path, fix markdownlint ([6509b9a](https://github.com/FaserF/repo-template/commit/6509b9a))
- **pages:** Grant packages: read for @faserf GitHub Packages install ([28b0d09](https://github.com/FaserF/repo-template/commit/28b0d09))
- **pages:** Authenticate @faserf scope against GitHub Packages ([2fa65fb](https://github.com/FaserF/repo-template/commit/2fa65fb))
- **ha-ui,pages:** Append .js for tokens.css.ts in ESM dist, bump 10.0.2, fix warn token ([41bbfe5](https://github.com/FaserF/repo-template/commit/41bbfe5))
- **ci,tokens:** Align v9 fleet ref, fix tokens CSS import, bump 10.0.1 for deps ([69bcda0](https://github.com/FaserF/repo-template/commit/69bcda0))
- **cast-core:** Guard acceptLoop against RejectedExecutionException on shutdown ([20e5d3b](https://github.com/FaserF/repo-template/commit/20e5d3b))
- **ci,tokens:** Add __version__ to check_kotlin_safety.py & export ./faserf-tokens.css ([4c620c3](https://github.com/FaserF/repo-template/commit/4c620c3))
- **update-core:** Lazy-load update cache and offload cache I/O off event loop ([36ddfbd](https://github.com/FaserF/repo-template/commit/36ddfbd))
- **ci,pages-template:** Trim test_ui_e2e.mjs <= 500 lines and use local --eco-accent var ([fc20f2a](https://github.com/FaserF/repo-template/commit/fc20f2a))
- **pages-template:** Eliminate tablet CLS by locking header height and using opacity-only hero fade ([ddf4917](https://github.com/FaserF/repo-template/commit/ddf4917))
- **addon-ui:** Use faserf-nonlinear-spin in SsoLoginScreen for strict UX compliance ([7b00448](https://github.com/FaserF/repo-template/commit/7b00448))
- **auth:** Compact opaque OIDC state for Telegram & ruff format ([#39](https://github.com/FaserF/repo-template/issues/39)) ([d6e9a71](https://github.com/FaserF/repo-template/commit/d6e9a71))
- **updater-core:** Read OkHttp response body inside single use block (9.1.2) ([34038ce](https://github.com/FaserF/repo-template/commit/34038ce))
- **messaging-hub-core:** Track source and test files under core package ([239c852](https://github.com/FaserF/repo-template/commit/239c852))
- **website-template:** Materialize demo SPA sub-routes and emit non-looping _redirects ([13b3a31](https://github.com/FaserF/repo-template/commit/13b3a31))
- **website-template:** Emit Cloudflare Pages _redirects SPA fallback for /demo/* ([2d7bb4a](https://github.com/FaserF/repo-template/commit/2d7bb4a))
- **ci,i18n,readme:** Resolve CI/linter failures, escape table pipes, and install HA verify deps ([b3feb2e](https://github.com/FaserF/repo-template/commit/b3feb2e))
- **compose-designsystem:** Add missing androidx.compose.ui.unit.dp import in ZeroGBackdropCanvas ([8bcb3bb](https://github.com/FaserF/repo-template/commit/8bcb3bb))
- **sdk,ha-templates,ci:** Avoid RFC1918 literals, offload manifest read, align astro-ui version stamp ([4ba243f](https://github.com/FaserF/repo-template/commit/4ba243f))
- **astro-ui:** Reserve tablet/mobile hero heights to eliminate CLS ([24f6d3c](https://github.com/FaserF/repo-template/commit/24f6d3c))
- **website-template:** Inline stylesheets to eliminate CSS-load CLS ([3f02092](https://github.com/FaserF/repo-template/commit/3f02092))
- **astro-ui:** Place data-i18n on hero action span to preserve icons and stop CLS ([fb3f334](https://github.com/FaserF/repo-template/commit/fb3f334))
- **tokens:** Use font-display optional to eliminate webfont CLS spikes ([bb3686b](https://github.com/FaserF/repo-template/commit/bb3686b))
- **astro-ui:** Add intrinsic 16:10 image dimensions to prevent mobile CLS ([6e7cf71](https://github.com/FaserF/repo-template/commit/6e7cf71))
- **astro-ui:** Bump 8.12.0, fix ShowcaseTabs img overflow, default visible data-reveal, sync lang aria-label ([22598a3](https://github.com/FaserF/repo-template/commit/22598a3))
- **astro-ui:** Bump 8.11.1, make ComparisonMatrix scrollable region keyboard-focusable ([6d5474c](https://github.com/FaserF/repo-template/commit/6d5474c))
- **website-template:** Sanitize dots from addon slugs to match Astro content IDs ([fd30e14](https://github.com/FaserF/repo-template/commit/fd30e14))
- **website-template:** Merge multi-doc YAML and skip overwriting existing addon docs/catalog ([d860699](https://github.com/FaserF/repo-template/commit/d860699))
- **website-template:** Align ha-panel demo output with ha-host.html (demo-data.json, preview-meta.json, bundle/) ([ffc9621](https://github.com/FaserF/repo-template/commit/ffc9621))

### ⚡ Performance

- **android-packages:** Demand-driven clocks, power-saver gates, HTTP pooling & 9.1.1 ([c5fd2c0](https://github.com/FaserF/repo-template/commit/c5fd2c0))
- **android:** Unify shared-clock skeletons, HTTP pool, SWR cache & HA WebSocket repo ([2567c60](https://github.com/FaserF/repo-template/commit/2567c60))

### 🎨 UI / Translations

- **ui:** Wave 0 core web kits a11y, native dialog, OLED fix, and privacy cleanup ([3be7ff7](https://github.com/FaserF/repo-template/commit/3be7ff7))
- **python:** Format check_kotlin_safety.py and OIDC modules with ruff ([321407e](https://github.com/FaserF/repo-template/commit/321407e))
- Apply ruff format to unformatted python files ([65de532](https://github.com/FaserF/repo-template/commit/65de532))
- **addon-sdk:** Ruff format release_cache.py ([35fc9c1](https://github.com/FaserF/repo-template/commit/35fc9c1))
- **i18n:** Remove duplicate helper definitions in i18n_formats_addons.py (F811) ([f65b98d](https://github.com/FaserF/repo-template/commit/f65b98d))
- **i18n:** Define LANG_FILE_RE, _normalize_lang, and _flatten_dict in i18n_formats_addons.py ([dea938d](https://github.com/FaserF/repo-template/commit/dea938d))
- **i18n:** Import shared helpers in i18n_formats_addons.py ([09e854fd](https://github.com/FaserF/repo-template/commit/09e854fd))
- **i18n:** Pass SKIP_DIRS into i18n_formats_addons._discover_ha_addons ([5eb3aab](https://github.com/FaserF/repo-template/commit/5eb3aab))
- **i18n:** Add __version__ to i18n_formats_addons.py ([1d51a2a](https://github.com/FaserF/repo-template/commit/1d51a2a))
- **i18n:** Split add-on discovery into i18n_formats_addons.py (<500 lines) ([164895a](https://github.com/FaserF/repo-template/commit/164895a))
- **python:** Format remaining files with ruff ([8b6ca87](https://github.com/FaserF/repo-template/commit/8b6ca87))
- **mcp:** Format mcp_server, mcp_server_base, and docs with ruff ([d23cb8b](https://github.com/FaserF/repo-template/commit/d23cb8b))
- **python:** Format release staging and sentinel auto-onboarding files with ruff ([dee3fa9](https://github.com/FaserF/repo-template/commit/dee3fa9))

### 📚 Documentation

- **agents:** Add privacy-safe fast access and testing guidance ([d1c2e28](https://github.com/FaserF/repo-template/commit/d1c2e28))
- **readme:** Skip .repo-template when introspecting CLI flags and API routes ([842434b](https://github.com/FaserF/repo-template/commit/842434b))

### 🔧 Maintenance

- **version:** Downgrade manual bump before automated release ([0303178](https://github.com/FaserF/repo-template/commit/0303178), [096d9b3](https://github.com/FaserF/repo-template/commit/096d9b3), [4b59756](https://github.com/FaserF/repo-template/commit/4b59756), +3 more)
- **fleet:** Register ha-infisical integration ([906dfe3](https://github.com/FaserF/repo-template/commit/906dfe3))
- **version:** Sync manifests & python packages to VERSION=9.1.2 ([d60def3](https://github.com/FaserF/repo-template/commit/d60def3))
- **version:** Restore VERSION=9.1.2 ([cd786ac](https://github.com/FaserF/repo-template/commit/cd786ac))
- **fleet:** Mark ha-revera merged into ha-smarthome-launcher ([#36](https://github.com/FaserF/repo-template/issues/36)) ([2a2a7c1](https://github.com/FaserF/repo-template/commit/2a2a7c1))

### 📦 Other Changes

- Merge commit '05ef50b' into HEAD ([1ae786a](https://github.com/FaserF/repo-template/commit/1ae786a))

## 8.10.0 (2026-12-24)

### ✨ New Features

- **website-wave2:** Add faserf-demo-runtime, deep ref extractor, demo verifier, and custom-domain README links ([ec14877](https://github.com/FaserF/repo-template/commit/ec14877))
- **ai-core:** Add shared runtime modes and outbound policy evaluator ([d588cf2](https://github.com/FaserF/repo-template/commit/d588cf2))
- **android-packages:** Pixel 11 Pro category settings, Google TV Streamer primitives, OOBE wizard & adaptive OTA UI ([c48846e](https://github.com/FaserF/repo-template/commit/c48846e))
- **website:** Upgrade @faserf/astro-ui 8.10.0, add website-template and reusable-website.yml ([883ed5e](https://github.com/FaserF/repo-template/commit/883ed5e))
- **ai-core:** Add faserf-ai-core, Bot API 9.x notify base, ThreadChatWorkspace, and 10-topic chat DTOs ([b6fd709](https://github.com/FaserF/repo-template/commit/b6fd709))
- **github-api:** Centralize GitHub API client with optional token and HA Sentinel proxy ([6973735](https://github.com/FaserF/repo-template/commit/6973735))
- **github:** Centralize cached, rate-limit-aware GitHub API clients ([#38](https://github.com/FaserF/repo-template/issues/38)) ([466a49b](https://github.com/FaserF/repo-template/commit/466a49b))

### 🐛 Bug Fixes

- **astro-ui:** Bump 8.11.1, make ComparisonMatrix scrollable region keyboard-focusable ([6d5474c](https://github.com/FaserF/repo-template/commit/6d5474c))
- **website-template:** Sanitize dots from addon slugs to match Astro content IDs ([fd30e14](https://github.com/FaserF/repo-template/commit/fd30e14))
- **website-template:** Merge multi-doc YAML and skip overwriting existing addon docs/catalog ([d860699](https://github.com/FaserF/repo-template/commit/d860699))
- **website-template:** Align ha-panel demo output with ha-host.html (demo-data.json, preview-meta.json, bundle/) ([ffc9621](https://github.com/FaserF/repo-template/commit/ffc9621))
- **astro-ui:** Bump 8.11.0, fix WCAG AA contrast, dock label-content-name, and horizontal overflow ([128349d](https://github.com/FaserF/repo-template/commit/128349d))
- **ha-templates:** Keep only submodules in __all__ to fix standalone import test ([284d585](https://github.com/FaserF/repo-template/commit/284d585))
- **ha-templates:** Add mypy ignore-errors header to github_api_base.py ([a0d5486](https://github.com/FaserF/repo-template/commit/a0d5486))

### 🎨 UI / Translations

- **addon-sdk:** Ruff format release_cache.py ([35fc9c1](https://github.com/FaserF/repo-template/commit/35fc9c1))

## 8.9.0 (2026-12-23)

### 🔄 CI / CD

- **ci:** Quote shell arrays in reusable-companion-ha-test for actionlint ([0e4ab45](https://github.com/FaserF/repo-template/commit/0e4ab45))
- **ci:** Apply ruff format to pgvector CI helper and tests ([8c0add7](https://github.com/FaserF/repo-template/commit/8c0add7))
- **ci:** Add pgvector test DB helper, companion HA workflow, and BuildKit secrets ([12fecef](https://github.com/FaserF/repo-template/commit/12fecef))
- **ci:** Sync pages-template version stamp to 8.8.0 and quote AAR_TASKS array ([1fb19c2](https://github.com/FaserF/repo-template/commit/1fb19c2))

## 8.8.0 (2026-12-23)

### ✨ New Features

- **android-packages:** Wire plugin-core and FaserfDeepLink.Store for v8.8.0 ([b38a27e](https://github.com/FaserF/repo-template/commit/b38a27e))

### 🐛 Bug Fixes

- **pixel-ai-core:** Escape inner class $ in AppPredictionBridge reflection strings ([23c3482](https://github.com/FaserF/repo-template/commit/23c3482))
- **updater-core:** Ensure single-ABI match outranks universal APK ([0de746b](https://github.com/FaserF/repo-template/commit/0de746b))
- **pixel-ai-core:** Access @SystemApi AppPredictionManager via reflection for public SDK compatibility ([b97dc8f](https://github.com/FaserF/repo-template/commit/b97dc8f))

## 8.7.1 (2026-12-23)

### ✨ New Features

- **android:** Add integration-core, privatedns-core, pixel-ai-core AARs and extend automation-core ([#37](https://github.com/FaserF/repo-template/issues/37)) ([a3334b4](https://github.com/FaserF/repo-template/commit/a3334b4))

### 🎨 UI / Translations

- **i18n:** Remove duplicate helper definitions in i18n_formats_addons.py (F811) ([f65b98d](https://github.com/FaserF/repo-template/commit/f65b98d))
- **i18n:** Define LANG_FILE_RE, _normalize_lang, and _flatten_dict in i18n_formats_addons.py ([dea938d](https://github.com/FaserF/repo-template/commit/dea938d))
- **i18n:** Import shared helpers in i18n_formats_addons.py ([09e854fd](https://github.com/FaserF/repo-template/commit/09e854fd))
- **i18n:** Pass SKIP_DIRS into i18n_formats_addons._discover_ha_addons ([5eb3aab](https://github.com/FaserF/repo-template/commit/5eb3aab))
- **i18n:** Add __version__ to i18n_formats_addons.py ([1d51a2a](https://github.com/FaserF/repo-template/commit/1d51a2a))
- **i18n:** Split add-on discovery into i18n_formats_addons.py (<500 lines) ([164895a](https://github.com/FaserF/repo-template/commit/164895a))
- **python:** Format remaining files with ruff ([8b6ca87](https://github.com/FaserF/repo-template/commit/8b6ca87))
- **mcp:** Format mcp_server, mcp_server_base, and docs with ruff ([d23cb8b](https://github.com/FaserF/repo-template/commit/d23cb8b))

### 📚 Documentation

- **readme:** Skip .repo-template when introspecting CLI flags and API routes ([842434b](https://github.com/FaserF/repo-template/commit/842434b))

### 🔧 Maintenance

- **fleet:** Mark ha-revera merged into ha-smarthome-launcher ([#36](https://github.com/FaserF/repo-template/issues/36)) ([2a2a7c1](https://github.com/FaserF/repo-template/commit/2a2a7c1))
- **version:** Downgrade manual bump before automated release ([3797e12](https://github.com/FaserF/repo-template/commit/3797e12))

## [8.4.0] - 2026-12-23

### Added
- Unified GitHub Releases update specification (`shared/ecosystem/update-check-spec.md`) and cross-language conformance fixtures (`shared/ecosystem/update-conformance/`).
- Python `faserf-update-core` package (`packages/faserf-update-core/`): ETag/304, persisted JSON cache, 24h TTL / 15m manual cooldown, `Retry-After`/`X-RateLimit-Reset` backoff, `releases.atom` & raw `CHANGELOG.md` fallbacks, Range-resumable SHA-256 download verifier, atomic directory swap with rollback, and desktop silent-install args.
- HA vendoring helper `scripts/ha_update_sync.py` wired into `scripts/fleet_sync/sync_apply.py` + thin `update_base.py` layer with atomic zip swap, rollback, and restart repair issue.
- Add-on SDK `register_update_routes` (`faserf-addon-sdk[update]`) and rate-limit backoff in `ETagReleaseCache`.
- TypeScript `@faserf/update-client` (`marked` + `DOMPurify` with defense-in-depth HTML escaping), enhanced `UpdateBanner` / `ChangelogModal` (multi-release, collapsible, GFM), `UpdateSettings`, `useUpdate`, and `ha-ui/markdown.ts` delegation.
- Android/Kotlin modules `de.faserf:updater-core`, `updater-ui` (Compose M3 + markdown renderer), `updater-shizuku`, and `updater-root`.
- Go module `github.com/FaserF/repo-template/go/updatecheck` (`go/updatecheck/v0.1.0`, notify-only with ETag/cache/fallbacks).
- C# notify-only update checker & SemVer precedence in `FaserF.Jellyfin.Common.Updates`.
- Canonical unified bash integration installer `shared/update/bash/faserf_integration_install.sh` (prerelease-aware awk comparator, ETag, Atom fallback, SHA-256, atomic swap, ownership guard).

### Fixed
- `scripts/release_packaging.py`: write asset basenames into `SHA256SUMS.txt`.
- `scripts/release_details.py`: treat `.dev` / `-dev` tags as prereleases.
- Removed duplicated `templates/ha-integration/update_base.py`, `templates/desktop-updater/`, and `templates/android-core/updater/`.

## [8.2.0] - 2026-12-23

### Added
- Wave 6A token groups in `faserf-tokens.json`: `springs`, `glassTiers`, `lyricsTokens`, and `tvOverscan`, generating `Faserf{Color,Motion,Glass,Tv}Tokens.kt` into `android-packages/compose-designsystem`.
- Added `--with-kotlin` drift check to `scripts/check_css_tokens.mjs` and wired it into `ci.yml` and `publish-packages.yml`.
- Split single `faserf-android-core` (8.1.0, never consumed) into 3 versioned Maven AARs under `android-packages/`: `de.faserf:compose-designsystem`, `de.faserf:media-core`, and `de.faserf:ecosystem-core`.
- Implemented Stage-A components (`FaserfGlassTier`, `FrameTimeGovernor`, `AmbientMeshBackdrop`, `PressableHint`, `SettledFlingBehavior`, `PlaybackProgressClock`, `ElasticThinScrubber`, `BeatReactiveBars`, `MorphingPlayerSheetHost`, `DpadFocusGraph`, `QueueDragMath`, `FaserfLogger`, `EncryptedPrefsFactory`) with JVM unit tests.
- Added Renovate `faserf-android-packages` group rule in `renovate/default.json`.

## [8.1.0] - 2026-12-23

### Added
- Extended `faserf-tokens.json` with `motion.duration.{xs,s,m,l}`, `motion.spring.{snappy,fluid,bouncy}`, `focus`, and `artwork` tokens; regenerated CSS, Dart, Kotlin, and HA UI outputs.
- Added `@faserf/ui-core` `motion.ts` (framer-motion spring/tween presets) and `media-connector.ts` (REST client, `PlaybackSocket` with backoff, monotonic state reducer, and `request_id` acks) with Vitest coverage.
- Added `android/faserf-android-core` (`de.faserf:faserf-android-core`) Compose design + connect library (`FaserfTokens`, `FaserfMotion`, `ArtworkPaletteExtractor`, `GlassSurface`, `Modifier.faserfFocus`, `ServiceDiscovery`, `MediaHubAuth`, `MediaHubApi`, `PlaybackSocket`) with JVM unit tests.
- Added `.github/workflows/publish-packages.yml` to publish `@faserf/*` npm packages and `de.faserf:faserf-android-core` Maven AAR on GitHub Packages.

## 2026.11.2 (2026-12-21)

- Maintenance and dependency updates.
## [6.2.0] - 2026-12-21

### Added
- Harvested and standardized reusable UI/UX components across `@faserf/ui-core`, `@faserf/ha-ui`, `@faserf/addon-ui`, and `@faserf/toolchain`:
  - Zero-dependency accessible SVG charts (`Sparkline`, `AreaTimeChart`, `DonutAllocationChart`, `BarComparisonChart`).
  - Lovelace custom card kit (`HaDashboardCardBase`, `registerFaserfCustomCard`, `defineHaDashboardConfig`).
  - Hierarchical `FileExplorer` / `TreeExplorer`, redacted `IssueReporter`, `LogViewer`, `ErrorBoundary`, `ConfirmModal` (`<dialog>`), `UnsavedChangesBanner`, `SecretTokenField`, `MeshBackdrop`, `usePwaInstall`, and `initTelegramMiniAppChrome`.
- Added `.shared/ui-core` sync to `sync_addon_ui_kit` plus `sync_kotlin_tokens_kit` and `sync_static_web_kit` in `scripts/fleet_sync/kits.py`.

### Fixed
- Eliminated legacy v5 `--ha-ui-glass-bg` / `color-mix(in srgb, ...)` drift on data cards across `@faserf/ha-ui` and `@faserf/addon-ui` (solid `--faserf-surface` for data, glass blur strictly for chrome).
- Unified `@faserf/addon-ui` `ResponsiveAppShell` breakpoint to `641px` (tablet/desktop rail vs mobile floating dock), fixed `data-faserf-oled`, and enforced `44px` tap targets.
- Replaced dark-only hardcoded colors in `@faserf/jellyfin-ui` and `pages-template` with semantic `light-dark()` tokens and removed `background-attachment: fixed` scroll jank.
- Extended `@faserf/ui-core` `parseColorLuminance()` to support `oklch(...)` and `hsl(...)` for HA 2026.12+ auto-theme detection.
- Fixed `Deploy GitHub Pages` default `template_ref` (`v6`), `node_version` (`24`), and release-tag trigger failure.

## [6.1.1] - 2026-12-21

- Maintenance and dependency updates.
## [5.0.2] - 2026-12-20

### Added
- Dynamic GitHub Releases timeline on `/changelog/` (`pages-template/scripts/fetch-changelog.mjs`), auto-updated on every published release with `Latest` / `Pre-release` badges, release dates, asset counts, and graceful `CHANGELOG.md` fallback.

## [5.0.1] - 2026-12-20

### Fixed
- `@faserf/ui-core` ESM `.js` import extension in `data-table.js` for non-inlined Vitest consumers.
- Auto base-path prefixing for `.pages.yml` splash links in `pages-template/scripts/ingest.mjs`.
- Multi-module `go.mod` subdirectory discovery in `reusable-ci.yml`.

## [5.0.0] - 2026-12-20

### Added
- Unified Design System v5.0.0 (`@faserf/tokens`, `@faserf/ui-core`, `@faserf/ha-ui`, `@faserf/addon-ui`, `@faserf/astro-ui`, `@faserf/pwa-core`, `@faserf/jellyfin-ui`) with `oklch` + `light-dark()` tokens, Auto/Light/Dark + OLED themes, and per-ecosystem accents (`ha`, `jellyfin`, `infra`, `app`).
- Starlight Pages v5 pipeline: MkDocs preprocessor, `validate-dist` link/image gate, structured `.pages.yml` splash cards, segmented `ThemeSelect`, docs PWA with 192/512/maskable icons, and bundled Mermaid.
- CI quality gates: `@axe-core/playwright` WCAG 2.2 AA scan, PWA installability checks, `version_stamp.py --check`, and `fleet.yml` manifest.

## [1.5.0] - 2026-12-16

### Added
- Universal `@faserf/ha-ui` (Lit 3) & `addon-ui` (React 19) kits with 120+Hz GPU-composited tokens (`faserf-tokens.css`), Revera-style floating thumb dock, chat/stream primitives (`ha-ui/chat.ts`, `addon-ui/ChatStream.tsx`), dynamic HA `OptionsFlow` config renderer, and `virtual:ha-repo-meta` About/README/Issues page.
- Opt-in Glassmorphic GitHub Pages generator (`scripts/render_pages.py` + `pages-template/`) and live multi-page reference docs (`docs/`).
- Renovate single-PR template sync (`customManagers` + `reusable-template-sync-pr.yml`) and intelligent workflow self-error reporting (`scripts/workflow_error_reporter.py` + `workflow-health-watch.yml`).
- Best-of-fleet `scripts/render_readme.py` with foolproof HTML section markers and universal `sponsors` / `.github/FUNDING.yml` support.
- Universal `bump_script_versions` and GitHub Release download/statistics reporting (`scripts/release_details.py`).

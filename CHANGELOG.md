# Changelog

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

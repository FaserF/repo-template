# Changelog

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

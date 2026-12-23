# Changelog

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

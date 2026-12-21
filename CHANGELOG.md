# Changelog

## 2026.11.2 (2026-12-21)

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

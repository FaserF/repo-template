# Changelog

## 2026.11.2 (2026-12-15)

- Maintenance and dependency updates.
## [1.5.0] - 2026-12-16

### Added
- Universal `@faserf/ha-ui` (Lit 3) & `addon-ui` (React 19) kits with 120+Hz GPU-composited tokens (`faserf-tokens.css`), Revera-style floating thumb dock, chat/stream primitives (`ha-ui/chat.ts`, `addon-ui/ChatStream.tsx`), dynamic HA `OptionsFlow` config renderer, and `virtual:ha-repo-meta` About/README/Issues page.
- Opt-in Glassmorphic GitHub Pages generator (`scripts/render_pages.py` + `pages-template/`) and live multi-page reference docs (`docs/`).
- Renovate single-PR template sync (`customManagers` + `reusable-template-sync-pr.yml`) and intelligent workflow self-error reporting (`scripts/workflow_error_reporter.py` + `workflow-health-watch.yml`).
- Best-of-fleet `scripts/render_readme.py` with foolproof HTML section markers and universal `sponsors` / `.github/FUNDING.yml` support.
- Universal `bump_script_versions` and GitHub Release download/statistics reporting (`scripts/release_details.py`).

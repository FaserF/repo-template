# Template Drift Guard & Auto-Revert

Files and README sections synced from `FaserF/repo-template` are **centralized** so bugfixes, security patches, and UI upgrades roll out automatically via Renovate.

## Why Direct Edits Are Reverted

If a template-managed file (such as `.github/workflows/*.yml`, `scripts/*`, `frontend/shared/*`, or auto-managed `README.md` blocks) is edited directly in a child repository:

1. Future Renovate template updates would conflict or overwrite your change.
2. `reusable-ci.yml` runs `scripts/check_template_drift.py --auto-revert` and automatically restores the canonical template version with a commit linking back to this page.

## How to Customize Safely (Without Triggering Reverts)

- **Repository Behavior & Features**: Configure everything in `.github/repo-config.yml` (see [Configuration](CONFIGURATION.md) and [Archetype Presets](PRESETS.md)).
- **README Content**: Edit **only** inside `<!-- readme:custom-start -->` and `<!-- readme:custom-end -->` (or set `readme.managed: false`).
- **Frontend UI**: Customize `frontend/panel/src/views/*` and `frontend/panel/src/index.ts`; never edit `frontend/shared/*`.
- **Global Improvements**: Open a PR or issue directly in `FaserF/repo-template` so every repository benefits.

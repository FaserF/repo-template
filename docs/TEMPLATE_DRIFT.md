# Template Drift Guard & Policy Checks

Files, caller workflows, and README sections synced from `FaserF/repo-template` are **centralized** so bugfixes, toolchain upgrades, and UI updates roll out automatically via Renovate.

## Policy Checks (`scripts/check_template_drift.py`)

In addition to checking for direct edits to template-managed files (and optionally auto-reverting them with `--auto-revert`), `check_template_drift.py` enforces four v6 fleet invariants:

| Check | Rule |
| :--- | :--- |
| **`renovate-preset`** | `.github/renovate.json` extends `github>FaserF/repo-template//renovate/default` and no root `renovate.json` exists. |
| **`no-duplicate-toolchain-deps`** | `frontend/package.json` does not duplicate `@faserf/toolchain` packages and `requirements_test.txt` does not duplicate `faserf-ha-templates[test]` packages. |
| **`faserf-version-floor`** | All `@faserf/*` npm packages, `faserf-ha-templates` / `faserf-addon-sdk` wheel URLs, and `.github/template-sync.json` `template_ref` are `>= v6`. |
| **`caller-only-workflows`** | Every `.github/workflows/*.y*ml` file is a thin caller to `FaserF/repo-template/.github/workflows/reusable-*.yml@v6+` unless explicitly listed in `keep_local_workflows`. |

## How to Customize Safely

- **Repository Behavior & Features**: Configure everything in `.github/repo-config.yml` (see [Configuration](CONFIGURATION.md) and [Archetype Presets](PRESETS.md)).
- **Repo-Specific Workflows**: Add their filenames to `keep_local_workflows: [...]` in `.github/repo-config.yml` to protect them from sync and `caller-only-workflows`.
- **README Content**: Edit **only** inside `<!-- readme:custom-start -->` and `<!-- readme:custom-end -->` (or set `readme.managed: false`).
- **Frontend UI**: Customize `frontend/panel/src/*`; keep `frontend/vite.panel.config.ts` on `@faserf/toolchain/vite/ha-panel`.
- **Global Improvements**: Open a PR or issue directly in `FaserF/repo-template` so every repository benefits.

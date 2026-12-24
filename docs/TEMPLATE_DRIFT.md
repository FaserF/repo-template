---
title: Template Drift Guard & Policy Checks
sidebar:
  label: Template Drift Guard
---

Files, caller workflows, and managed README blocks synced from `FaserF/repo-template` are **centralized** so bugfixes, toolchain upgrades (Node 24/26, Python 3.14/3.15, Go 1.25–1.27), and `@faserf/*` `v10.0.0` UI updates roll out via one Renovate PR.

## Policy Checks (`scripts/check_template_drift.py`)

`check_template_drift.py` detects direct edits to template-managed files (supporting `--auto-revert` in CI) and enforces four fleet policy invariants:

| Check | Enforced Rule |
| :--- | :--- |
| **`renovate-preset`** | `.github/renovate.json` exists and extends `github>FaserF/repo-template//renovate/default`; retired root `renovate.json` does not exist. |
| **`no-duplicate-toolchain-deps`** | `frontend/package.json` does not duplicate packages owned by `@faserf/toolchain` (Vite, Vitest, TypeScript, Lit, ESLint, Prettier, Tailwind v4, etc.); `requirements_test.txt` does not duplicate `faserf-ha-templates[test]` packages (Ruff, Mypy, Pytest, Bandit, etc.). |
| **`faserf-version-floor`** | All `@faserf/*` npm specs, `faserf-ha-templates` / `faserf-addon-sdk` wheel URLs, and `.github/template-sync.json` `template_ref` meet the active template major floor (v10 fleet target). |
| **`caller-only-workflows`** | Every `.github/workflows/*.y*ml` file is a thin caller to `FaserF/repo-template/.github/workflows/reusable-*.yml@v<major>` unless explicitly listed in `keep_local_workflows`. |

> [!NOTE]
> **Exempt Contexts:** Drift checks are skipped automatically inside `FaserF/repo-template` itself, for bot actors (`faserf-hermes-agent[bot]`, `renovate[bot]`, `dependabot[bot]`), and on sync branches (`renovate/*`, `dependabot/*`, `chore/standardize-hermes-template`).

## Retired Files Removed During Sync

`scripts/fleet_sync/constants.py` removes legacy config files automatically when synchronizing child repositories:

- `renovate.json` (replaced by `.github/renovate.json`)
- `.github/workflows/auto-labeler.yml` and `.github/workflows/fleet-sync.yml`
- `uv.lock`, `mypy.ini`, `pytest.ini` (centralized toolchain configuration)
- `.pre-commit-config.yaml` (in `ha-integration` repositories)

## How to Customize Safely

- **Repository Behavior & Testing**: Configure all overrides in `.github/repo-config.yml` (see [Configuration](CONFIGURATION.md) and [Archetype Presets](PRESETS.md)).
- **Site Configuration**: Place site-specific settings in `.website.yml` or `.pages.yml` (see [Website & Pages](WEBSITE_AND_PAGES.md)).
- **Repo-Specific Workflows**: List their exact filenames under `keep_local_workflows: [...]` in `.github/repo-config.yml` to exempt them from sync and `caller-only-workflows`.
- **README Content**: Edit strictly inside `<!-- readme:custom-start -->` and `<!-- readme:custom-end -->`, or disable managed rendering with `readme.managed: false`.
- **Frontend UI**: Customize `frontend/panel/src/*`; keep build configs pointed at `@faserf/toolchain`.
- **Line-Limit Exceptions**: Add concrete per-file paths with a mandatory `reason` (`>= 8` chars) in `.github/hermes-repo.yml` (see [CI Workflows](CI_WORKFLOWS.md)).
- **Upstream Changes**: Open a PR or issue in `FaserF/repo-template` so every fleet repository receives the fix via [Renovate Sync](RENOVATE_SYNC.md).

> [!IMPORTANT]
> Never pin third-party GitHub Actions directly in child repositories; reusable workflows centralize `actions/checkout@v7`, `actions/setup-python@v7`, `actions/setup-node@v7`, and `actions/github-script@v9`.

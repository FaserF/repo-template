# Renovate Single-PR Release Train (`v6`)

`FaserF/repo-template` ships a shared Renovate preset (`renovate/default.json`) so every child repository receives **one consolidated release-train PR** (`FaserF stack`) for all FaserF toolchain, UI kit, wheel, and template updates. See [CI Workflows](CI_WORKFLOWS.md) for validation details.

## Child Configuration

Every downstream repository uses a minimal `.github/renovate.json` (root-level `renovate.json` is retired and removed during sync):

```json
{
  "$schema": "https://docs.renovatebot.com/renovate-schema.json",
  "extends": [
    "github>FaserF/repo-template//renovate/default"
  ]
}
```

Repo-specific `customManagers` may be added alongside `extends` and are preserved by `fleet_template_sync.py`.

## What `renovate/default.json` Does

- **Disables child toolchain churn**:
  - npm `devDependencies` except `/^@faserf\//` (centralized in `@faserf/toolchain`).
  - `requirements_test.txt` / `requirements-dev.txt` except `faserf-ha-templates` / `faserf-addon-sdk`.
  - `github-actions` updates except `FaserF/repo-template` reusable workflows.
- **Release-train grouping**:
  - Groups `@faserf/*`, `FaserF/repo-template` (workflow tags + `.github/template-sync.json` `template_ref`), and `faserf-ha-templates` / `faserf-addon-sdk` wheel URLs into **`FaserF stack`** (`schedule: at any time`, `platformAutomerge: true` for minor/patch).
  - Major bumps land in **`FaserF stack (major)`** with label `needs-review` and `automerge: false`.
- **Runtime dependencies**: Home Assistant `manifest.json` requirements, Dockerfiles, and runtime app dependencies keep Renovate's default individual-PR behavior (with `widen` for HA manifests and `aiohttp` disabled).
- **Jellyfin `.NET 10` plugins**: Plugins targeting `net10.0` with `Jellyfin.Controller` also extend `github>FaserF/repo-template//renovate/jellyfin-plugin` to pin EF Core, `Microsoft.Data.Sqlite`, and `Npgsql` packages to Jellyfin's host runtime ABI.

## Automatic Materialization & Panel Rebuild

When Renovate opens a `FaserF stack` PR (`renovate/faserf-stack*`), `.github/workflows/template-sync-pr.yml` invokes `reusable-template-sync-pr.yml@v6`:

1. Runs `python .repo-template/scripts/fleet_template_sync.py --local --repo-path . --apply`.
2. If `frontend/package.json` exists, authenticates against GitHub Packages (`@faserf`), runs `npm ci && npm run build`, and regenerates panel bundles (`custom_components/*/static/panel/*.js{,.br,.gz}`).
3. Commits all synced files and rebuilt bundles directly onto the Renovate PR branch.

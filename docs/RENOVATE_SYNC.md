---
title: Renovate Single-PR Release Train
sidebar:
  label: Renovate Sync
---

`FaserF/repo-template` ships a shared Renovate preset (`renovate/default.json`) so every downstream repository receives **one consolidated release-train PR** (`FaserF stack`) for all toolchain, UI kit, Python wheel, and template workflow updates.

## Release-Train Flow

```mermaid
sequenceDiagram
    participant RT as FaserF/repo-template (v10)
    participant RN as Renovate Bot
    participant PR as Child Repo PR (renovate/faserf-stack*)
    participant WF as reusable-template-sync-pr.yml@v10
    participant CI as reusable-ci.yml@v10

    RT->>RN: New SemVer release (tags + @faserf/* + wheels)
    RN->>PR: Open single grouped "FaserF stack" PR
    PR->>WF: Trigger template-sync-pr.yml
    WF->>WF: Rebase PR onto base branch
    WF->>WF: Run fleet_template_sync.py --local --apply
    WF->>WF: Rebuild panel bundles (Node 26, npm ci && npm run build)
    WF->>PR: Commit synced files & bundles to PR branch
    PR->>CI: Run 3-tier validation matrix
    CI-->>PR: Minor/patch green -> auto-merge · major -> needs-review
```

## Child Configuration

Every downstream repository uses a minimal `.github/renovate.json`. Root-level `renovate.json` is retired and deleted automatically during template sync.

```json
{
  "$schema": "https://docs.renovatebot.com/renovate-schema.json",
  "extends": [
    "github>FaserF/repo-template//renovate/default"
  ]
}
```

Repo-specific `customManagers` placed alongside `extends` are preserved by `scripts/fleet_template_sync.py`.

### Jellyfin `.NET 10` Plugins

Plugins targeting `net10.0` with `Jellyfin.Controller` also extend `renovate/jellyfin-plugin.json`:

```json
{
  "$schema": "https://docs.renovatebot.com/renovate-schema.json",
  "extends": [
    "github>FaserF/repo-template//renovate/default",
    "github>FaserF/repo-template//renovate/jellyfin-plugin"
  ]
}
```

This pins `Microsoft.Data.Sqlite`, `Microsoft.EntityFrameworkCore*` (`<=10.0.14`), `Npgsql.EntityFrameworkCore.PostgreSQL` (`<=10.0.2`), `Npgsql` (`<=10.0.3`), and `Microsoft.Extensions.*` (`<11.0.0`) to Jellyfin's host runtime ABI while tracking `FaserF.Jellyfin.Common` from GitHub Packages NuGet.

## What `renovate/default.json` Enforces

- **Eliminates duplicate child churn**:
  - Disables non-`@faserf/*` npm `devDependencies` (centralized in `@faserf/toolchain`).
  - Disables `requirements_test.txt` / `requirements-dev.txt` updates except `faserf-ha-templates` / `faserf-addon-sdk`.
  - Disables third-party `github-actions` updates except `FaserF/repo-template` reusable workflows.
  - Preserves explicit Python `3.14` fallback pins in `setup-python` steps.
- **Release-train grouping**:
  - **`FaserF stack`** (minor/patch/pin/digest): groups `@faserf/*`, `FaserF/repo-template` workflow tags, `.github/template-sync.json` `template_ref`, and `faserf-ha-templates` / `faserf-addon-sdk` wheel URLs (`schedule: at any time`, `platformAutomerge: true`, label `template-sync`).
  - **`FaserF stack (major)`**: major bumps land in one PR with `automerge: false` and labels `template-sync`, `needs-review`.
  - **`faserf-android-packages`**: groups `de.faserf:*` Gradle Maven AAR updates atomically (`platformAutomerge: true`).
  - **`all non-major dependencies`**: groups remaining minor/patch/digest updates weekly (`before 6am on monday`, Europe/Berlin) to prevent PR storms.
- **Pre-release safety**: Never auto-merges `-alpha`, `-beta`, `-dev`, `-next`, `-canary`, `-nightly`, or `-rc` versions (`automerge: false`, label `needs-review`).
- **Home Assistant compatibility**: Uses `rangeStrategy: "widen"` on `custom_components/*/manifest.json` and `requirements*.txt`, and disables built-in `aiohttp` updates in HA manifests.

## Automatic Materialization & Rebuild

When Renovate opens `renovate/faserf-stack*` or `renovate/faserf-repo-template*`, `reusable-template-sync-pr.yml@v10`:

1. Rebases the PR branch cleanly onto the base branch.
2. Resolves `template_ref` from `.github/template-sync.json` and checks out `FaserF/repo-template` at that tag.
3. Runs `python .repo-template/scripts/fleet_template_sync.py --local --repo-path . --apply` (Python `3.14+`) and aligns wheel URLs.
4. If `frontend/package.json` exists, builds with Node **26** (`npm ci && npm run build`) and commits regenerated bundles (`custom_components/*/static/panel/*.js{,.br,.gz}`) onto the PR branch.

> [!NOTE]
> See [Template Drift Guard](TEMPLATE_DRIFT.md) for the drift checks verifying your `.github/renovate.json` and version floors, and [CI Workflows](CI_WORKFLOWS.md) for how auto-merge respects `needs-review` and pre-release labels.

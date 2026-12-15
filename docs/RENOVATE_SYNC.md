# Renovate Single-PR Template Sync

`FaserF/repo-template` tracks updates via semantic GitHub Releases (`v1.x.y`) so **Renovate** manages template upgrades identically to package dependencies. See [CI Workflows](CI_WORKFLOWS.md) for validation details.

## How It Works

1. `.github/renovate.json` defines a `customManagers` regex rule watching `"template_ref"` in `.github/template-sync.json` (`datasource: github-releases`, `depName: FaserF/repo-template`).
2. A grouped `packageRules` entry (`"groupName": "FaserF/repo-template"`) combines `github-actions` reusable workflow tags (`reusable-*.yml@v1.x.y`) and `template-sync.json` into **one single PR** per release.
3. When Renovate opens that PR, `.github/workflows/template-sync-pr.yml` invokes `reusable-template-sync-pr.yml`, which runs `fleet_template_sync.py --local --repo-path . --apply` using your repo's `.github/repo-config.yml`.
4. Any updated scripts, `frontend/shared/` kits, `README.md`, `FUNDING.yml`, or `ISSUE_TEMPLATE`s are committed directly onto the same Renovate PR branch.

## Zero-Touch Onboarding

- Any repository containing `.github/repo-config.yml` and `.github/renovate.json` (or onboarded once via `fleet-sync.yml`) receives the grouped rule + `template-sync-pr.yml`.
- Any future SemVer release on `FaserF/repo-template` is immediately recognized by Renovate as an update.

# Modular Reusable CI/CD Workflows

All repositories invoke thin caller workflows pointing to `FaserF/repo-template/.github/workflows/reusable-*.yml`, auto-detecting project capabilities at runtime. See [Archetype Presets](PRESETS.md) for per-type flags.

## 3-Tier Execution Matrix (`short` / `normal` / `full`)

`reusable-ci.yml` runs `scripts/ci_matrix_detect.py` to classify every repository across **11 FaserF archetypes** (`ha-integration`, `ha-addon`, `docker-stack`, `python`, `go`, `jellyfin-plugin`, `flutter`, `node`, `php`, `docs`, `config`) and resolve the execution depth:

| Tier | Trigger | Executed Layers |
| :--- | :--- | :--- |
| **`short`** | Draft PR, docs-only diff, manual dispatch | Encoding, private-data diff, Ruff/ESLint/Actionlint, fast smoke unit tests, static UI contract |
| **`normal`** | PR to default branch, push to default branch | Full unit + API/backend smoke + Hassfest/HACS/Quality Scale + UX/low-perf/responsive compliance + build + Docker build smoke + ShellCheck |
| **`full`** | Release, tag, schedule, `full-ci` label, manual dispatch | Everything in `normal` + Playwright E2E (desktop/mobile/compact/offline/screenshots) + PWA asset check + BATS/installer suite + Bandit (warn-only) |

## Safe Auto-Fix Policy

- Formatting auto-fixes (`ci.autofix_pr: true`) are **strictly opt-in and PR-only** (never push directly to `main`/`master`, forks, or drafts).

| Workflow | Purpose | Auto-Detected Capabilities |
| :--- | :--- | :--- |
| `reusable-ci.yml` | Parallel 3-Tier Validation & Testing | `detect`, `backend` (Python/HA/Go/.NET/Flutter/PHP), `frontend` (multi-path `frontend/`, `web/`, `admin/`, `panel/`, root), `infra-and-docker`, `e2e` |
| `reusable-linter.yml` | Tiered Code Quality | Ruff, ESLint, Actionlint, Markdownlint, ShellCheck, Encoding, Bandit (full tier warn-only) |
| `reusable-ui-audit.yml` | UI/UX Contract & Playwright E2E | `astro`, `pages`, `addon-ui`, `ha-panel`, `web-spa`, `fullstack`, live `--url`/`--health-url`, `--check-offline`, screenshot artifacts |
| `reusable-release.yml` | Semantic / CalVer Releases | Auto-builds `frontend/package.json`, packages HACS zip, injects dynamic deprecation banners, updates changelogs |
| `reusable-deploy-docs.yml` | GitHub Pages Deployment | Builds Glassmorphic Pages (`pages.enabled: true`) via `render_pages.py` or falls back to `mkdocs build` |
| `reusable-template-sync-pr.yml` | Renovate Sync Materializer | Runs `fleet_template_sync.py --local` inside Renovate template PRs |
| `reusable-security-scanner.yml` | Security | CodeQL, secret/private-data diff guard, baseline `.gitleaks.toml` / `.bandit` |
| `maintenance.yml` | Cleanup & Retention | Prunes merged PR artifacts, old runs, and GHCR tags via `scripts/cleanup_ghcr.js` |
| `workflow-health-watch.yml` | Self-Error Reporting | Scans failed runs across repos, filters out target-repo errors, and files deduplicated template-bug issues via `faserf-hermes-agent[bot]` |

## Runner Routing & Quota Conservation

All template workflows automatically balance GitHub-hosted runners (`ubuntu-latest`) and local self-hosted runners (`["self-hosted", "linux"]`, e.g., Dell Precision worker):

- **Public repositories**: Default to `ubuntu-latest` to preserve free GitHub-hosted runner minutes.
- **Private repositories**: Default to `["self-hosted", "linux"]` so private repos consume zero GitHub Actions quota unless `vars.USE_GITHUB_RUNNERS == 'true'` is explicitly configured.
- **Quota fallback / override variables** (Repository or Organization Variables):
  - `USE_SELF_HOSTED_RUNNERS=true` / `FORCE_SELF_HOSTED_RUNNER=true` / `USE_GITHUB_RUNNERS=false`: Route all compatible jobs to `["self-hosted", "linux"]`.
  - `ENABLE_PRIVATE_PAGES=true`: Allow `reusable-deploy-docs.yml` on private repos (GitHub Pro/Enterprise).
  - `ENABLE_PRIVATE_CODEQL=true`: Allow CodeQL on private repos.

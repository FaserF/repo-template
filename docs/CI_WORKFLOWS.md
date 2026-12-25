---
title: Modular Reusable CI/CD Workflows (v11)
sidebar:
  label: CI Workflows
---

All fleet repositories invoke **thin caller workflows** pointing to `FaserF/repo-template/.github/workflows/reusable-*.yml@v11` (44 reusable workflows, 72 workflow files total). Project capabilities and execution depth are auto-detected at runtime. Exempt repo-specific workflows via `keep_local_workflows: [...]` in `.github/repo-config.yml` (see [Configuration](CONFIGURATION.md) and [Archetype Presets](PRESETS.md)).

> [!IMPORTANT]
> **v11 Action & Runtime Baseline:** Workflows pin `actions/checkout@v7`, `actions/setup-python@v7` (Python **3.14 / 3.15**), `actions/setup-node@v7` (Node **24 / 26**), `actions/setup-dotnet@v6` (.NET **10.0**), and `actions/github-script@v9` by commit SHA. Go modules target **1.25–1.27**. Legacy `reusable-openhands-resolver.yml` has been removed (migrated to `reusable-ai-solver.yml@v11` via codemod).

## 3-Tier Execution Matrix (`short` / `normal` / `full`)

`reusable-ci.yml` delegates to `reusable-ci-core.yml` and runs `scripts/ci_matrix_detect.py` (backed by `scripts/ci_matrix_capabilities.py` and `scripts/ci_matrix_paths.py`) to classify every repository across all known archetypes (`ha-integration`, `ha-addon`, `ha-config`, `docker-stack`, `docker`, `python`, `go`, `jellyfin-plugin`, `dotnet`, `flutter`, `android`, `node`, `astro`, `web`, `php`, `docs`, `config`, `generic`).

```mermaid
flowchart LR
    T["Trigger / Event"] --> D["ci_matrix_detect.py\n(Archetype + Changed Domains)"]
    D --> S{"Resolved Tier"}

    S -->|"Draft PR, docs-only,\nor manual short"| T1["Tier 1: short\nEncoding & private-data diff\nRuff / ESLint / Actionlint\nFast smoke tests\nStatic UI contract"]

    S -->|"PR / push to default branch,\npre-release (beta/rc/nightly)"| T2["Tier 2: normal\nEverything in short +\nFull unit & API smoke tests\nHassfest / HACS / Quality Scale\nUX compliance & build smoke\nDocker smoke & ShellCheck"]

    S -->|"Stable release, tag, schedule,\nfull-ci label, manual full"| T3["Tier 3: full\nEverything in normal +\nHA Dev live / Docker E2E\nJellyfin & Container Playwright E2E\nFlutter / Android E2E\nDependency audit & Bandit"]

    T1 --> G["Auto-Merge Green Bot PRs\n(reusable-ci.yml)"]
    T2 --> G
    T3 --> R["Release & Post-Release Verify\n(reusable-release.yml)"]
```

## Core Reusable Workflow Catalog

### Validation, E2E & Site Builds

| Workflow | Purpose | Key Behavior / Safety |
| :--- | :--- | :--- |
| `reusable-ci.yml` | Entrypoint + Bot Auto-Merge | Calls `reusable-ci-core.yml`, then auto-merges green Renovate/Dependabot/bot PRs (skipping `needs-review`, `rc`, `prerelease`, `no-merge`) |
| `reusable-ci-core.yml` | Parallel 3-Tier Validation Matrix | Orchestrates detect, backend, frontend, infra/Docker, .NET (`setup-dotnet@v6`), and E2E jobs across all archetypes |
| `reusable-linter.yml` | Tiered Code Quality & Limits | Ruff, Mypy, ESLint, Actionlint, Markdownlint, ShellCheck, encoding, **<= 500-line guard**, Bandit |
| `reusable-ha-dev-live-test.yml` | HA Dev Live Testbed + Fallback | Mutex lock, manifest/entity/error/panel verification, auto-rollback, ephemeral HA Core Docker fallback |
| `reusable-jellyfin-e2e.yml` | Jellyfin Plugin Container E2E | `setup-dotnet@v6`, `meta.json`/`manifest.json` coherence, live `jellyfin/jellyfin` boot, plugin load & ABI log guard |
| `reusable-container-e2e.yml` | Container Boot, Health & UI E2E | Builds `Dockerfile` (`load: true`), polls health/API, runs `test_api_smoke.py` & Playwright `test_ui_e2e.mjs` |
| `reusable-ui-e2e.yml` | Cross-Theme Playwright E2E | Viewport matrix (`390x844`, `820x1180`, `1440x900`) × `light`/`dark`/`oled` + axe-core WCAG 2.2 AA |
| `reusable-ui-audit.yml` | UI Drift & Token Parity Audit | Runs UI contract and `@faserf/tokens` checks across frontend packages |
| `reusable-website.yml` | Flagship Product Site + `/docs/` | Builds `website-template` (Astro 7.5+ + `@faserf/astro-ui` + Pagefind) to GitHub Pages, Cloudflare Pages, or both |
| `reusable-pages.yml` | Lean Starlight Docs Site | Builds `pages-template` (Astro Starlight + Mermaid v13) from `.pages.yml` and `docs/*.md` |
| `reusable-cloudflare-pages.yml` | Cloudflare Pages Deploy | Direct Pages artifact publish with optional custom domain verification |

### Release, Packaging, Mobile & Security

| Workflow | Purpose | Key Behavior / Safety |
| :--- | :--- | :--- |
| `reusable-release.yml` | 4-Stage Release Confidence Gate | `resolve-plan` → blocking `pre-release-ci` (`full` on stable) → `ai-verify` → publish + `SHA256SUMS.txt` → `post-release-verify` |
| `reusable-docker-build.yml` | GHCR Build + Health & Rollback | Multi-arch QEMU build, stack snapshot, deploy, health poll, and failure alert |
| `reusable-android-apk.yml` | Android APK Build & Sign | Gradle APK build for companion and standalone Android apps |
| `reusable-android-e2e.yml` | Virtual Android E2E | Uniform containerized Redroid (`redroid/redroid:15.0.0_64only-latest`) + `faserf-ctl` / Maestro / crash scan |
| `reusable-desktop-e2e.yml` | Desktop Installer & Compose E2E | Windows silent install/control/uninstall + Linux `xvfb-run` Compose UI tests against Docker fixtures |
| `reusable-android-maven-publish.yml` | Maven AAR/JAR Publish | Dynamically discovers modules from `settings.gradle.kts` when `modules` input is omitted; publishes `de.faserf:*` to GitHub Packages |
| `reusable-flutter-ci.yml` | Flutter CI & Targets | Companion workflows: `reusable-flutter-web.yml`, `reusable-flutter-apk.yml`, `reusable-flutter-windows.yml` |
| `reusable-codeql.yml` | CodeQL Static Analysis | Language-aware security scanning across PRs and default branch |
| `reusable-security-scanner.yml` | Secret & Credential Scan | Powered by `scripts/security_scanner.py` with bot-aligned alerts |

### Fleet Automation, Issue Lifecycle & AI Governance

| Workflow | Purpose | Related Guide / Caller |
| :--- | :--- | :--- |
| `reusable-template-sync-pr.yml` | Renovate PR Materialization | [Renovate Sync](RENOVATE_SYNC.md) — syncs template files & rebuilds panel bundles on Node 26 |
| `reusable-ai-solver.yml` | Scoped Issue/PR Solver | [Fleet & AI Governance](FLEET_AND_AI_GOVERNANCE.md) — replaces removed `reusable-openhands-resolver.yml` |
| `reusable-ai-verify.yml` | Pre-Release AI Risk Gate | Inspects `last_tag..HEAD`; blocks when `risk_level=high` |
| `reusable-pr-reviewer.yml` | Automated PR Review | Diff-scoped review, line-limit enforcement, and policy feedback |
| `reusable-swarm-review.yml` | 7+2 Pillar Swarm Review | Paired with `swarm-review.yml` |
| `reusable-issue-triage.yml` | Issue Triage & Labeling | Paired with `reusable-labeler.yml`, `reusable-pr-automation.yml` |
| `reusable-close-fixed-issues.yml` | Close Fixed Issues | Paired with `close-fixed-issues.yml` |
| `reusable-link-checker.yml` | Broken Link Audit | Paired with `link-checker.yml` |
| `reusable-maintenance.yml` | Scheduled Maintenance | Paired with `reusable-dev-bump.yml`, `reusable-scheduled-beta.yml`, `reusable-manual-bump-guard.yml`, `reusable-deprecated-guard.yml` |

## Centralized Releases, Version Stamping & Changelogs

All version bumps, changelog updates, tags, and GitHub Releases flow strictly through **`reusable-release.yml`**:

- **Single release pipeline** — `reusable-release.yml` runs `resolve-plan` → blocking `pre-release-ci` (`full` on stable) → `ai-verify` → version stamp + changelog + GitHub Release (`SHA256SUMS.txt`) → `post-release-verify`. Do not bump versions or publish tags manually.
- **Lockstep version stamping (`scripts/version_stamp.py`)** — Reads root `VERSION` (`11.0.0`) and keeps versions aligned across root `pyproject.toml`, all 5 Python SDK `packages/*/pyproject.toml` (incl. `faserf-update-core>=` pins), `FaserF.Jellyfin.Common.csproj`, `frontend-template/*` (9 packages + `showcase` + scaffolds), `website-template`, `pages-template`, `shared-tokens/*.json`, `scripts/*.py`, `scripts/fleet_sync/constants.py`, and `docs/*.md` headers/titles. Run `--check` in CI to catch drift.
- **Automated changelogs (`scripts/generate_changelog.py`)** — Generates categorized release notes from conventional commits (with issue/PR links and deprecation callouts) during the release run.
- **Manual bump protection (`reusable-manual-bump-guard.yml`)** — Guards pushes to the default branch; reverts unauthorized version bumps and dispatches `release.yml`.

## Universal `<= 500`-Line Limit Guard

`scripts/check_file_line_limit.py` runs as a blocking gate in both `reusable-linter.yml` and `scripts/ai_critic_gate.py`:

- **Scope**: All git-tracked source code, tests, Markdown docs, agent rules, skills, and GitHub workflows must stay **`<= 500` lines** (target `< 250`).
- **Auto-exclusions**: `CHANGELOG.md`, lockfiles, `LICENSE*`/`NOTICE*`, translation/locale/i18n JSON, `strings.json`, `demo-data.json`, `project_manifest.json`, `vendor/`, `static/assets/`, `*.min.*`, `*.bundle.*`, `*.map`, `*.d.ts`, `*.svg`, and binaries.
- **Explicit exemptions**: Concrete per-file paths with a mandatory `reason` (`>= 8` chars) in `.github/repo-config.yml` (wildcards and `max_lines > 500` are rejected):

```yaml
line_limit:
  exclude:
    - path: vendor_upstream/script.pl
      reason: "Upstream vendored script maintained externally"
```

## Runner Routing & Quota Conservation

- **Public repositories**: Default to `ubuntu-latest`.
- **Private repositories**: Default to `["self-hosted", "linux"]` unless `vars.USE_GITHUB_RUNNERS == 'true'`.
- **Heavy job routing**: Heavy jobs (`docker`, `dotnet`, `flutter`, `e2e`, `ha-live-e2e`, `jellyfin-e2e`, `container-e2e`) can target `["self-hosted", "linux", "heavy"]` when `vars.RUNNER_ROUTING_V2 == 'true'`.
- **Pinned refs**: Caller workflows pass `template_ref: v11` so helper scripts stay aligned with the workflow version.

> [!TIP]
> Browse the full list of reusable callers under `.github/workflows/reusable-*.yml`. For site deployment options, compare `reusable-website.yml` and `reusable-pages.yml` in [Website & Pages](WEBSITE_AND_PAGES.md).

# Modular Reusable CI/CD Workflows (`v7`)

All fleet repositories invoke **thin caller workflows** pointing to `FaserF/repo-template/.github/workflows/reusable-*.yml@v7`, auto-detecting project capabilities at runtime. Repo-specific workflows may be exempted via `keep_local_workflows: [...]` in `.github/repo-config.yml`. See [Archetype Presets](PRESETS.md) for per-type flags.

## 3-Tier Execution Matrix (`short` / `normal` / `full`)

`reusable-ci.yml` runs `scripts/ci_matrix_detect.py` (v4, backed by `scripts/ci_matrix_capabilities.py`) to classify every repository across all FaserF archetypes (`ha-integration`, `ha-addon`, `ha-config`, `docker-stack`, `docker`, `python`, `go`, `jellyfin-plugin`, `flutter`, `android`, `node`, `astro`, `web`, `php`, `docs`, `config`) and resolve execution depth and `e2e_strategy`:

| Tier | Trigger | Executed Layers |
| :--- | :--- | :--- |
| **`short`** | Draft PR, docs-only diff, manual dispatch | Encoding, private-data diff, Ruff/ESLint/Actionlint, fast smoke unit tests, static UI contract |
| **`normal`** | PR to default branch, push to default branch, pre-release (`beta`/`rc`/`nightly`) | Full unit + API/backend smoke + Hassfest/HACS/Quality Scale + UX/responsive compliance + build + Docker build smoke + Jellyfin live container load + ShellCheck |
| **`full`** | Stable release, tag, schedule, `full-ci` label, manual dispatch | Everything in `normal` + HA Dev live/fallback E2E + Container boot/API/UI Playwright E2E + Flutter web/APK smoke + dependency audit + Bandit (warn-only) |

## Universal E2E & Release Gate Workflows

| Workflow | Purpose | Auto-Detected Capabilities / Safety |
| :--- | :--- | :--- |
| `reusable-ci.yml` | Parallel 3-Tier Validation & E2E | `detect`, `backend`, `frontend`, `infra-and-docker`, `e2e`, `ha-live-e2e`, `jellyfin-e2e`, `container-e2e` |
| `reusable-ha-dev-live-test.yml` | HA Dev Live Testbed + Docker Fallback | Mutex lock (`/lock`/`/unlock`), private-repo `X-GitHub-Token`, manifest/entity/error/panel check, auto-rollback, ephemeral HA Core Docker fallback (exit `42`) |
| `reusable-jellyfin-e2e.yml` | Jellyfin Plugin Live Container E2E | `meta.json`/`manifest.json` coherence, official `jellyfin/jellyfin` boot, plugin load & reflection/ABI log guard |
| `reusable-container-e2e.yml` | Container Boot, Health & UI E2E | Builds `Dockerfile` (`load: true`), waits for health/API, runs `test_api_smoke.py` & Playwright `test_ui_e2e.mjs` |
| `reusable-release.yml` | 4-Stage Release Confidence Pipeline | `resolve-plan` -> blocking `pre-release-ci` (`full` on `stable`, `normal` on pre-release) -> `ai-verify` -> publish + `SHA256SUMS.txt` -> `post-release-verify` (HACS/Jellyfin checksum + HMAC webhook) |
| `reusable-docker-build.yml` | GHCR Build + Komodo Health & Rollback | Dynamic QEMU platforms, `GetStack` snapshot, `PullStack` + `DeployStack`, health polling, HMAC alert on failure |
| `reusable-ai-solver.yml` | Scoped OmniRoute Issue/PR Solver | Multi-stack `ai_critic_gate.py`, shared `ai_lease.py` lock preventing Oracle Hermes collisions, auto `hermes:escalate` handoff |
| `reusable-ai-verify.yml` | Pre-Release AI Verification Gate | Inspects `last_tag..HEAD` diff, enforces risk gate (`risk_level=high` blocks) |
| `reusable-security-scanner.yml` | Secret & Credential Remediation | Extracted `scripts/security_scanner.py`, bot identity aligned, HMAC webhook alert on secret hits |
| `reusable-linter.yml` | Tiered Code Quality | Ruff, Mypy, ESLint, Actionlint, Markdownlint, ShellCheck, Encoding, **File Line Limit Guard (≤ 500L)**, Bandit (all helper fetches pinned to `template_ref`) |

## Universal ≤ 500-Line Limit Guard

`scripts/check_file_line_limit.py` runs as a blocking check in both `reusable-linter.yml` (full repo) and `scripts/ai_critic_gate.py` (changed files in `ai-verify` / `ai-solver` / `pr-reviewer`).

- **Scope**: ALL git-tracked code, tests, docs/Markdown, agent rules, skills, and GitHub workflows must stay **≤ 500 lines** (target `< 250`).
- **Auto-exclusions**: `CHANGELOG.md`, lockfiles, `LICENSE*`/`NOTICE*`, `**/translations/*.json`, `**/locales/*.json`, `**/i18n/*.json`, `strings.json`, `demo-data.json`, `project_manifest.json`, `**/vendor/**`, `**/static/assets/**`, `publish/*.xml`, `*.min.*`, `*.bundle.*`, `*.map`, `*.d.ts`, `*.svg`, and binaries.
- **Explicit exemptions**: Only concrete per-file paths with a mandatory `reason` (≥ 8 chars) in `.github/hermes-repo.yml` (`wildcards` and `max_lines > 500` are rejected):

  ```yaml
  line_limit:
    exclude:
      - path: vendor_upstream/script.pl
        reason: "Upstream vendored script maintained externally"
  ```

## Runner Routing & Quota Conservation

- **Public repositories**: Default to `ubuntu-latest`.
- **Private repositories**: Default to `["self-hosted", "linux"]` unless `vars.USE_GITHUB_RUNNERS == 'true'`.
- **3-Tier heavy routing (`vars.RUNNER_ROUTING_V2=true`)**: Heavy jobs (`docker`, `dotnet`, `flutter`, `e2e`, `ha-live-e2e`, `jellyfin-e2e`, `container-e2e`) request `["self-hosted", "linux", "heavy"]` so the Oracle runner orchestrator dispatches them directly to Dell x64 DinD while light lint/triage/review jobs run on Oracle ARM64.
- **No unpinned `main` fetches**: Every reusable workflow pins helper downloads to `inputs.template_ref` (`v7`).

---
id: devops/ci-workflows-and-local-preflight
title: CI Workflows, GHCR/Komodo Release & Local Preflight
category: devops
summary: Migrate GitHub Actions to thin FaserF/repo-template v11 reusable workflows, GHCR + Komodo deployment stacks, runner quota routing, and local preflight checks.
recommended_for: [all, docker, python, node, go, android-app, ha-integration, ha-addon]
replaces:
  - tasks/optimize_docker_github_workflows.md
  - tasks/local_ci_preflight.md
  - deployment/ghcr.io_release_preparation.md
---

# Playbook: CI Workflows, GHCR/Komodo Release & Local Preflight

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect `.github/workflows/`, `.github/repo-config.yml`, and `Dockerfile` / `docker-compose.yml` before asking.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target, Ownership & DevOps Objective:**
  1. **Target Repository:** Which `@FaserF` repository are we configuring or optimizing?
  2. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for shared `repo-template` workflow updates + agreed target delivery) or contributor PR mode?
  3. **Primary Objective:** Migrate legacy workflows to thin `reusable-*.yml@v11` callers, configure GHCR + Komodo container deployment, or run/harden local preflight verification on `dell-worker`?
- **Round 2 — Pipeline & Deployment Choices:**
  1. **Release & Container Strategy:** SemVer vs. CalVer, GHCR multi-arch (`linux/amd64`, `linux/arm64` for `oracle-vm`), and Komodo stack healthcheck contract (`/api/health` or `/api/health/live`)?
  2. **Verification Tier:** Fast local preflight (`ruff`/`mypy`/`pytest`/`npm`/`go` + `docker build`) vs. full container/UI E2E gate (`reusable-container-e2e.yml` / `reusable-ui-audit.yml`)?

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Downstream repos must use **thin caller workflows** (`FaserF/repo-template/.github/workflows/reusable-*.yml@v11`) controlled by `.github/repo-config.yml` — never maintain standalone multi-hundred-line CI/release YAMLs per repo.
- **Upstream Missing CI Capabilities:** If a workflow input, build stage, or reusable check is missing in `FaserF/repo-template/.github/workflows/reusable-*.yml`, add it to **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open an upstream PR for everyone else** — then call it from the child repository.
- **Tooling Routing:** Use **local `gh` CLI** (`gh workflow`, `gh run list`, `gh run view --log-failed` with `--json`/`--jq`) for CI diagnostics, and **MCPHub MCP** (`$MCPHUB_URL`) or SSH (`ssh dell-worker`, `ssh oracle-vm`) for external stack/container inspection.

## 3. Execution Blueprint & Dec 2026 (`v11`) Standards

1. **Modern `v11` GitHub Actions & Quota Routing:**
   - Pin official actions to Dec 2026 releases (`actions/checkout@v7`, `actions/setup-python@v7`, `actions/setup-node@v7`, `actions/github-script@v9`, `actions/setup-java@v6`, `gradle/actions/setup-gradle@v6`).
   - Configure `concurrency:` groups, `paths:` / `paths-ignore:` filters, `workflow_dispatch:`, and `USE_GITHUB_RUNNERS` hysteresis routing (`ubuntu-latest` preferred, self-hosted Linux fallback when quota is low).
2. **GHCR & Komodo Stack Deployment:**
   - Publish OCI-labeled images to `ghcr.io` using `GITHUB_TOKEN` (with graceful GHCR-only operation when optional registry secrets are absent).
   - Provide clean `docker-compose.yml` definitions with explicit healthchecks, persistent volumes, and `${VAR:-}` env placeholders injected at runtime via Infisical / Komodo (never commit real secrets or `.env`).
3. **Local Preflight Before Push (`dell-worker` Preferred):**
   - Run the exact linter, typecheck, unit-test, line-limit (`<= 500`), and Docker build commands locally before pushing to eliminate trial-and-error CI commits.

## 4. Verification Checklist

- [ ] `scripts/check_template_drift.py` (where present) and YAML/actionlint checks pass.
- [ ] Local preflight checks (linters, tests, container build/healthcheck) succeed cleanly.
- [ ] All workflow and config files are `<= 500` lines and leak zero private domains, IPs, or secrets.

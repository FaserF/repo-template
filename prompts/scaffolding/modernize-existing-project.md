---
id: scaffolding/modernize-existing-project
title: Modernize Existing Project to v11 Standards
category: scaffolding
summary: Refactor and upgrade an existing repository to FaserF/repo-template v11 modularity, typing, logging, and CI standards without breaking architecture.
recommended_for: [all, python, node, go, android-app, ha-integration, ha-addon, jellyfin-plugin]
replaces:
  - scaffolding/existing_project.md
  - roles/standard_agent.md
---

# Playbook: Modernize Existing Project (`v11` Alignment)

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect the repo silently, then clarify decisions.**
> Auto-detect the stack, `.github/repo-config.yml`, file sizes, and test runners before asking questions. Use `ask_question` (or numbered choices with `(Recommended)` defaults).

- **Round 1 — Target, Delivery & Modernization Scope:**
  1. **Target Repository:** Confirm the `@FaserF` repository (from `fleet.yml` or local path).
  2. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for upstream template work + agreed target delivery) or contributor mode (feature branch + PR)?
  3. **Modernization Focus:** Full `v11` alignment (CI + SDKs + tokens + `<= 500`-line split), targeted module refactor, or runtime/dependency upgrade (Python 3.14+, Node 24/26, Go 1.25+)?
- **Round 2 — Refactoring Boundaries:**
  1. **Backward Compatibility:** Public APIs, config schemas, DB migrations, or entity unique IDs that must remain strictly unchanged?
  2. **Centralization Candidates:** Present any duplicated helpers/workflows/UI code discovered in the repo and confirm extracting them to `FaserF/repo-template`.

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Audit the target repo for duplicated scripts, legacy workflow YAML, vendored CSS tokens, custom update checkers, or raw HTTP wrappers. Replace them with `FaserF/repo-template` `v11` offerings (`reusable-*.yml@v11`, `@faserf/*` v11 packages, `faserf-*` SDKs, `faserf-update-core`).
- **Upstream Missing Features:** When a pattern in the project solves a general problem missing from `FaserF/repo-template`, extract and ship it in **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open an upstream PR for everyone else** — before refactoring the downstream repo to import it.
- **Tooling Routing:** Use **local `gh` CLI** (`gh pr`, `gh issue`, `gh run`, `gh workflow`, `gh repo` with `--json`/`--jq`) for GitHub state/CI inspection, and **MCPHub MCP** (`$MCPHUB_URL`) for external integrations.

## 3. Execution Blueprint & Dec 2026 (`v11`) Standards

1. **Preserve Stack Identity (Zero Unrequested Framework Swaps):**
   - Modernize idioms within the project's established architecture rather than introducing competing frameworks.
2. **Enforce the `<= 500`-Line Universal Ceiling (Target `< 250` Lines):**
   - Split oversized source files, tests, docs, and workflows into cohesive sub-modules with clean re-exports so external imports stay backward-compatible.
3. **Code Hygiene & Observability:**
   - Replace `raise e` with `raise ... from e` or bare `raise`; eliminate all silent `except: pass` blocks.
   - Adopt unified redacted logging (`faserf_ha_templates.logging_base`, `faserf_addon_sdk.logging_utils`, or `createFaserfLogger` from `@faserf/ui-core`).
   - Add missing strict type annotations and health/readiness probes where applicable.
4. **Toolchain Floor:**
   - Align configs with Python **3.14/3.15**, Node.js **24/26**, Go **1.25–1.27**, and GitHub Actions `@v7`/`@v9` (never downgrade modern versions).

## 4. Verification Checklist

- [ ] All existing + new tests pass without weakening any assertions.
- [ ] `scripts/check_template_drift.py` (when applicable), linters, and typecheckers pass cleanly.
- [ ] Every modified/created file is `<= 500` lines and free of private domains, VPN/Tailscale IPs, or secrets.
- [ ] Stage only explicitly touched files (never `git add -A`, `git stash`, or `git reset --hard`).

---
title: Agent Workflow Best Practices & Recommendations
sidebar:
  label: Agent Best Practices
---

# Agent Workflow Best Practices & Recommendations (`v11` · Dec 2026)

Practical guidelines and architectural recommendations for humans and AI coding agents operating across `@FaserF` repositories.

---

## 1. Why Interactive `/grill-me` Beats One-Shot Prompts

Early prompt libraries forced `"NO INTERACTIVITY. IMMEDIATE EXECUTION"`, which routinely produced wrong-repo edits, duplicated boilerplate, or conflicting architectural assumptions.

### Recommended `/grill-me` Workflow

1. **Fact-Find First, Ask Second:** Never ask the user questions the repository already answers (`pyproject.toml`, `package.json`, `.github/repo-config.yml`, `fleet.yml`, `git status`). Read those silently first.
2. **Round 1 — Settle Scope & Ownership:** Confirm target repository, actor delivery mode (`FaserF` owner vs. contributor PR), and exact success criteria. Skip any field the user already provided.
3. **Round 2 — Settle High-Impact Trade-Offs:** Present 2–3 concrete design choices with `(Recommended)` on the first option of every question.
4. **Plan Gate for Multi-File Work:** Present a concise implementation plan before modifying multiple modules or repositories, then execute and verify end-to-end.

---

## 2. Template-First Centralization (`FaserF/repo-template` SSoT)

Treat downstream repositories as thin domain applications built on top of `FaserF/repo-template`.

### Decision Matrix: Upstream vs. Downstream

| Capability | Where It Belongs | Canonical `repo-template` Location |
| :--- | :--- | :--- |
| CI, linting, E2E, CodeQL, release, runner quota | **Upstream (`repo-template`)** | `.github/workflows/reusable-*.yml` + `scripts/` |
| Color palettes, spacing, typography, dark/OLED themes | **Upstream (`repo-template`)** | `frontend-template/shared-tokens` (`@faserf/tokens@11` DTCG `oklch()`) |
| Reusable web/HA/add-on/Jellyfin UI components | **Upstream (`repo-template`)** | `frontend-template/*`, `website-template/`, `pages-template/` |
| HA coordinator/config-flow/logging/repair base classes | **Upstream (`repo-template`)** | `packages/faserf-ha-templates`, `packages/faserf-addon-sdk` |
| Update checkers & SHA-256 release verification | **Upstream (`repo-template`)** | `packages/faserf-update-core`, `go/updatecheck`, `android-packages/*` |
| Resilient external HTTP client (`ETag`/304/rate-limit) | **Upstream (`repo-template`)** | `packages/faserf-update-core` |
| Domain-specific entities, routes, parsers, business rules | **Downstream Target Repo** | `custom_components/<domain>/`, `src/`, `backend/`, `feature/` |

### Owner vs. Contributor Delivery Rule

- **When operating as Repository Owner (`FaserF`):**
  1. Implement, lint, and test the missing shared feature in `FaserF/repo-template`.
  2. Commit and push **directly to `FaserF/repo-template` `main`**.
  3. Update the downstream target repository to consume the centralized feature and push/deliver per target scope.
- **When operating as Any Other User / External Contributor:**
  1. Implement and test the missing shared feature on a clean feature branch of `FaserF/repo-template`.
  2. Open a single-responsibility **Pull Request** against `FaserF/repo-template`.
  3. Open a corresponding **Pull Request** on the downstream repository referencing the upstream PR.

---

## 3. Tool Routing Matrix: Local `gh` CLI vs. External MCPHub MCP

Routing every operation through the right tool keeps token consumption low, avoids credential sprawl, and prevents rate-limit bans.

| Task Domain | Recommended Tool | Pattern & Best Practice |
| :--- | :--- | :--- |
| **GitHub PRs, Issues, Runs, Releases, Repos** | **Local `gh` CLI** *(mandatory)* | Use `gh pr`, `gh issue`, `gh run`, `gh workflow`, `gh release`, `gh repo` with `--json <fields> --jq <expr>`. Fall back to `gh api` only when no subcommand exists (see [GitHub CLI Standard](../github-cli.md)). |
| **External Tools & Third-Party Services** | **MCPHub MCP Gateway** *(mandatory)* | Connect exclusively through `$MCPHUB_URL` (`Authorization: Bearer $MCPHUB_TOKEN`) for external MCP tools (Playwright, HA, ADB, docs, search). Do not spin up duplicate local MCP servers or commit per-tool tokens. |
| **Heavy Builds, Full Test Suites, Docker, Gradle** | **`ssh dell-worker`** *(or local worker shell)* | Run `pytest`, `npm run build`, `go test ./...`, and container builds on `dell-worker` before pushing. |
| **24/7 Container Stacks & Gateway Logs** | **`ssh oracle-vm`** | Inspect live ARM64 container logs, Komodo stacks (`:9120`), MCPHub, and OmniRoute (`:20128/v1`). |
| **Home Assistant Live/Dev Verification** | **`ssh ha` + `ha-api --compact`** | Use `ha-api states --compact <filter>` and `ha-api logs --tail 30 --level error` plus HA dev add-ons for low-token smoke tests. |
| **Android APK / Compose UI Verification** | **ADB via MCPHub (`:5555`)** | Install debug APKs, inspect UI trees, and pull `logcat` on the virtual Android testbed (physical devices require explicit user approval). |
| **Runtime Secrets in Local Tests/Dev** | **Infisical (`$INFISICAL_HOST`)** | Run `infisical run -- <command>` to inject secrets into memory; never write real secrets into `.env` or source files. |

---

## 4. Day-to-Day Engineering Best Practices

1. **Targeted Reads & Batch Execution:** Read specific line ranges (`StartLine`/`EndLine`) rather than dumping whole files, and batch independent searches, reads, and edits in parallel turns.
2. **Modular `<= 500`-Line Architecture:** Keep every source file, test, doc, rule, skill, and workflow `<= 500` lines (aim for `< 250` lines). Split growing modules early with clean re-exports.
3. **Protocol 413 Git Hygiene:** Never run `git add -A`, `git stash`, `git reset --hard`, or `git push --force`. Stage explicit paths (`git add <file>`), create temporary backup refs (`git branch backup/...`) before complex rebases, and commit with conventional commit messages.
4. **Local Single-File Preflight First:** Run the single affected test file (`pytest tests/test_x.py`) and linter (`ruff check`, `eslint`, `golangci-lint`) locally before running full suites or triggering GitHub Actions (`USE_GITHUB_RUNNERS` quota preservation).
5. **Public-Repo Privacy Guardrail:** Before pushing to any public repository, verify zero occurrences of personal domains, VPN/Tailscale/RFC1918 IPs, OS user-home directory paths, or raw credentials.

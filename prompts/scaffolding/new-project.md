---
id: scaffolding/new-project
title: New Project Bootstrap (v10 Template-First)
category: scaffolding
summary: Scaffold a production-ready repository wired to FaserF/repo-template v10 presets, SDKs, Renovate, and fleet.yml.
recommended_for: [python, node, go, android-app, ha-integration, ha-addon, jellyfin-plugin, web]
replaces:
  - scaffolding/new_project.md
---

# Playbook: New Project Bootstrap (`v10` Template-First)

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — never scaffold blindly.**
> Use `ask_question` (when available) or numbered multiple-choice questions with `(Recommended)` defaults. Skip only items the user already explicitly provided.

- **Round 1 — Identity, Archetype & Ownership:**
  1. **Repository Name & Path:** What is the target repository slug (`FaserF/<name>` or custom owner/path) and visibility (`public` vs. `private`)?
  2. **Archetype Preset (`docs/PRESETS.md`):** Which `repo-template` preset fits (`ha-integration`, `ha-addon`, `python`, `go`, `android-app`, `jellyfin-plugin`, `web`, `generic`)?
  3. **Actor & Delivery Mode:** Are we acting as repository owner `FaserF` (`(Recommended)` direct push to `main` + `fleet.yml` registration) or as an external contributor (fork/branch + PR)?
- **Round 2 — Stack, UI & Deployment Choices:**
  1. **Runtime & Storage:** Confirm runtime baseline (Python 3.14/3.15, Node 24/26, Go 1.25–1.27, Kotlin/Compose, .NET 10) and state layer (stateless, PostgreSQL 18/19 + `pgvector`, HA `Store`, etc.).
  2. **Frontend / Docs Surface:** None, Starlight `.pages.yml`, flagship Astro `.website.yml`, or `@faserf/*` v10 UI panel?
  3. **Upstream Template Check:** Do we need any new shared helper, preset, or SDK feature in `FaserF/repo-template` before scaffolding?

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Never invent bespoke CI YAML, custom CSS token files, duplicate HTTP retry clients, or standalone update checkers. Inherit thin caller workflows (`FaserF/repo-template/.github/workflows/reusable-*.yml@v10`), `.github/renovate.json` (`github>FaserF/repo-template//renovate/default`), `@faserf/tokens@10`, `faserf-*` SDKs, and `shared/api_client/`.
- **Upstream Missing Capabilities:** If the new project needs a reusable workflow input, SDK helper, or UI primitive missing from `FaserF/repo-template`, build and test it in **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open an upstream PR for any other contributor** — then consume it cleanly in the new repo.
- **Tooling Routing:** Use **local `gh` CLI** (`gh repo`, `gh pr`, `gh workflow`, `gh run` with `--json`/`--jq`) for all GitHub operations and **MCPHub MCP** (`$MCPHUB_URL`) for external systems (HA, ADB, Playwright, docs).

## 3. Execution Blueprint & Dec 2026 (`v10`) Standards

1. **Template Governance Files:**
   - Create `.github/repo-config.yml` from the selected archetype preset, `.github/renovate.json`, `AGENTS.md`, `LICENSE`, `SECURITY.md`, `VERSION` (`0.1.0`), and `README.md` with managed `<!-- readme:... -->` markers.
   - Add thin caller workflows (`ci.yml`, `linter.yml`, `release.yml`, `pr-reviewer.yml`, `ai-solver.yml`, `hermes-bot.yml`) referencing `reusable-*.yml@v10` and pinned official actions (`actions/checkout@v7`, `actions/setup-python@v7`, `actions/setup-node@v7`, `actions/github-script@v9`).
2. **Modular Domain Architecture (`<= 500` Lines per File):**
   - Separate domain logic, transport/API adapters, and UI components into focused modules (target `< 250` lines).
   - Enforce strict typing (`mypy` / `pyright`, TypeScript `strict: true`), explicit UTF-8 I/O, unified `@faserf` redacted logging, and `raise ... from err` exception hygiene (`except: pass` and `raise e` forbidden).
3. **Secrets & Privacy:**
   - Provide `.env.example` with safe placeholders only; inject live development secrets via Infisical (`infisical run -- ...`). Never commit personal domains, VPN/Tailscale IPs, home paths, or credentials in public repos.
4. **Fleet Registration (Owner Mode):**
   - Register new `@FaserF` repositories alphabetically in `FaserF/repo-template/fleet.yml`.

## 4. Verification Checklist

- [ ] Linters & typechecks pass (`ruff check`, `mypy`/`pyright`, `eslint`/`tsc`, or `golangci-lint`).
- [ ] Unit tests (`pytest`, `npm test`, or `go test ./...`) cover core entrypoints and error paths.
- [ ] Every committed file is `<= 500` lines and passes privacy/secret checks.
- [ ] Committed as `faserf-hermes-agent[bot]` (or active user identity when requested) using conventional commits.

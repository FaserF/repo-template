---
name: prompt-playbooks
description: >-
  Browse and execute centralized FaserF v11 engineering prompt playbooks from
  repo-template across any managed fleet repository or local path. Activate
  whenever the user asks to run, list, or pick a prompt playbook, or wants a
  guided /grill-me workflow for scaffolding, modernizing, UI/UX polish, backend
  refactoring, feature audits, clean PR prep, CI/Komodo migration, arc42/agent
  metadata docs, or Home Assistant 2026.12+ integrations/add-ons/operations.
---

# FaserF Prompt Playbooks Skill

Use this skill to execute standardized `FaserF/repo-template` playbooks (`prompts/<category>/<slug>.md`) against any `@FaserF` repository with an always-on `/grill-me` intake and strict Template-First centralization.

## Step 1: Discover Context Silently (Do Not Block on Facts You Can Read)

1. Resolve the `repo-template` root in order: current repo (if `prompts/README.md` exists), sibling `../repo-template`, or global synced cache `~/.gemini/config/cache/repo-template/`.
2. Read `<TPL_DIR>/prompts/README.md` to identify matching playbooks (`scaffolding/*`, `architecture/*`, `quality/*`, `devops/*`, `docs/*`, `homeassistant/*`).
3. Read `<TPL_DIR>/fleet.yml` (and inspect sibling directories `../<repo>` if available) so you know the exact managed `@FaserF` repositories, archetypes, and languages.
4. Read the chosen playbook `<TPL_DIR>/prompts/<category>/<slug>.md` (or launch via `python3 <TPL_DIR>/scripts/run_prompt.py`).

## Step 2: Mandatory Adaptive `/grill-me` Interview (Before Writing Code)

Always use the `ask_question` tool (with `(Recommended)` on the first option of each question) to settle open decisions in 1–2 rounds. Skip only facts the user already explicitly stated or that you verified directly from the repo.

### Round 1 — Target, Ownership & Scope

Ask together in one `ask_question` call:

1. **Playbook** *(ask only if ambiguous)*: Recommend the best-fitting playbook from `prompts/README.md`.
2. **Target Repository**: Offer likely `@FaserF/<repo>` candidates from `fleet.yml` / local sibling checkouts (plus current workspace if applicable).
3. **Ownership & Delivery Mode**:
   - `(Recommended) Repository Owner (FaserF): push shared upstream additions directly to FaserF/repo-template main; commit target repo changes per scope`
   - `Contributor / External Context: open focused Pull Requests (both upstream on FaserF/repo-template and on the target repository)`
4. **Primary Objective**: Confirm the concrete feature, audit, refactor, or migration boundary.

### Round 2 — Playbook-Specific Architecture Decisions

After inspecting the target repository's `AGENTS.md`, `.github/repo-config.yml`, and manifest files, ask the 2–3 playbook-specific design questions defined in Section 1 of the selected playbook.

## Step 3: Enforce Template-First Centralization & Tooling Rules

1. **Centralize via `FaserF/repo-template` First:**
   - Never duplicate shared CI workflows, design tokens (`@faserf/tokens@11`), UI kits (`@faserf/*`), Python/Go/Android/.NET SDKs, resilient HTTP clients (`faserf-update-core`), or lint scripts inside downstream repositories.
   - If a reusable capability is missing in `FaserF/repo-template`, implement and verify it in **`FaserF/repo-template` first**:
     - **Repository Owner (`FaserF`):** Commit and push directly to `FaserF/repo-template` `main`.
     - **Everyone else:** Open a clean, single-purpose Pull Request against `FaserF/repo-template`.
   - Then wire the downstream target repository to consume the centralized template capability.
2. **Tooling Routing:**
   - **Local `gh` CLI:** Use `gh pr`, `gh issue`, `gh run`, `gh workflow`, `gh release`, and `gh repo` with `--json` / `--jq` for all GitHub operations.
   - **External MCPHub MCP:** Route all external service/tool integrations (Home Assistant, ADB, Playwright, docs, search) through MCPHub (`$MCPHUB_URL` with `Authorization: Bearer $MCPHUB_TOKEN`).
3. **Plan & Verify:** For multi-file work, align on a concise implementation plan, execute cleanly (`<= 500` lines per file, strict typing, zero privacy leaks), and run the playbook's verification checklist before committing.

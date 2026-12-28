---
id: docs/project-metadata-and-arc42
title: Agent Metadata (AGENTS.md / Manifests) & Manual arc42 Docs
category: docs
summary: Generate timestamp-free AGENTS.md, project_manifest.json, project_connections.json, and opt-in manual workflow_dispatch arc42 architecture documentation.
recommended_for: [all]
replaces:
  - tasks/generate_project_metadata.md
  - tasks/generate_project_documentation_ARC42.md
---

# Playbook: Agent Metadata & Manual `arc42` Architecture Documentation

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect existing `AGENTS.md`, `docs/`, `.pages.yml` / `.website.yml`, and manifest files before asking.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target, Ownership & Documentation Deliverables:**
  1. **Target Repository:** Which `@FaserF` repository are we documenting?
  2. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for shared `repo-template` doc/generator tooling + agreed target delivery) or contributor PR mode?
  3. **Deliverables to Generate/Update:**
     - `(Recommended) Agent Context Trio` (`AGENTS.md` + `project_manifest.json` + `project_connections.json`)
     - `arc42 Architecture Docs` (`docs/arc42/` + manual-only `workflow_dispatch` refresher)
     - `Both Agent Context Trio and arc42 Docs`
- **Round 2 — Publishing & Automation Choices:**
  1. **Docs Site Integration:** Wire new architecture docs into existing `.website.yml` (`website-template`) or `.pages.yml` (`pages-template` Starlight) navigation?
  2. **Generator Script Centralization:** Reuse/extend `FaserF/repo-template` manifest/docs scripts rather than keeping one-off generator scripts in the target repo?

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Reuse `FaserF/repo-template` documentation engines (`website-template`, `pages-template`), baseline `AGENTS.md` rules, and shared manifest/doc helpers.
- **Upstream Missing Generators/Templates:** If a reusable manifest parser, arc42 template, or reusable manual docs workflow belongs across multiple repos, add it to **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open an upstream PR for everyone else** — then invoke it from the target repository.
- **Tooling Routing:** Use **local `gh` CLI** (`gh repo`, `gh workflow`, `gh pr` with `--json`/`--jq`) locally, and **MCPHub MCP** (`$MCPHUB_URL`) for OpenWiki or external docs lookup.

## 3. Execution Blueprint & Dec 2026 (`v12`) Standards

1. **Agent Context Trio (Zero Timestamp-Only Churn):**
   - `AGENTS.md`: Concise (`<= 250` lines), repo-tailored architecture summary, CLI commands, fast access/testing patterns, local `gh` CLI + MCPHub MCP mandate, and `FaserF/repo-template` centralization rule.
   - `project_manifest.json` & `project_connections.json`: Deterministic, AST/structure-derived entrypoint, model, service, API, and cross-layer feature maps. **Never** write volatile timestamps (`generated_at`, `timestamp`, `synced_at`) that trigger no-op diffs.
2. **Setup Profiles, Hardware Recommendations & Plugin Catalog:**
   - Document **Recommended Setup** (direct interfaces only, sanitized `*.example.com` endpoints) and **Minimum Generic Setup** tables plus generic **Hardware Recommendations** in `SETUP.md` (with concise anchor links from `README.md`).
   - For repos with `plugins/`, enrich every plugin's `README.md` & `DOCS.md`, validate with `scripts/validate_plugins.py`, and generate `docs/reference/plugins-catalog.md` deterministically via `scripts/generate_plugins_catalog.py --check`.
3. **Modular `arc42` Architecture Docs (`docs/arc42/`):**
   - Split sections 01–12 across concise Markdown files (`<= 500` lines each, target `< 250` lines) with supported Mermaid v13 diagrams (`flowchart`, `sequenceDiagram`, `stateDiagram-v2`, `classDiagram`, `erDiagram`) and quoted special-character labels.
   - If adding an automation workflow (`.github/workflows/architecture-docs-manual.yml`), trigger **strictly on `workflow_dispatch`** (never on `push`, `pull_request`, or `schedule`), with an opt-in `use_ai` boolean input.

## 4. Verification Checklist

- [ ] Re-running any metadata/doc/catalog script produces a clean `git diff` (idempotent, zero timestamp churn).
- [ ] `.markdownlint-cli2.jsonc` rules pass, all links resolve, and every file is `<= 500` lines.
- [ ] `SETUP.md` covers Recommended vs. Minimum Setup and generic Hardware Recommendations (when applicable).
- [ ] Zero personal domains, VPN/Tailscale IPs, home paths, or secrets in public repositories.

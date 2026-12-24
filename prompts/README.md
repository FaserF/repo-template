# FaserF Prompt Playbooks (`v10` · December 2026)

Centralized, interactive AI engineering playbooks replacing the retired `FaserF/AI-prompts` repository. Every playbook enforces an **interactive `/grill-me` design-tree interview** before modifying code and routes reusable engineering capabilities upstream through **`FaserF/repo-template`**.

## 3 Ways to Run a Playbook

1. **In-Chat via Antigravity Workspace Skill (`.agents/skills/prompt-playbooks/SKILL.md`):**
   Open `FaserF/repo-template` in Antigravity (IDE, App, or `agy` CLI) and ask to run or browse a playbook (e.g., *"Run the feature-audit playbook"* or *"Scaffold a new HA integration"*). The agent automatically launches the `/grill-me` interview asking which repository, delivery mode, and options to target.
2. **From Terminal via Interactive CLI Launcher (`scripts/run_prompt.py`):**

   ```bash
   # List all 10 consolidated playbooks
   python3 scripts/run_prompt.py --list

   # Interactive picker (selects playbook + target repo from fleet.yml and launches agy)
   python3 scripts/run_prompt.py

   # Pre-select playbook & repo and print ready-to-paste prompt
   python3 scripts/run_prompt.py --playbook devops/ci-workflows-and-local-preflight --repo ShieldDNS --print-only
   ```

3. **Manual Copy-Paste (Any AI IDE / Agent):**
   Copy any playbook Markdown file below into Antigravity, Claude Code, Cursor, or Paseo. Because every playbook embeds the **Mandatory Interactive `/grill-me` Intake** block at the top, the agent will still interview you (target repo, owner vs. PR mode, scope, and architecture choices) before touching code.

## Playbook Catalog

| ID | Playbook | Primary Use Case |
| :--- | :--- | :--- |
| `scaffolding/new-project` | [New Project Bootstrap](scaffolding/new-project.md) | Scaffold a `v10`-compliant repository wired to `repo-template` presets, SDKs, Renovate, and `fleet.yml` |
| `scaffolding/modernize-existing-project` | [Modernize Existing Project](scaffolding/modernize-existing-project.md) | Refactor an existing repo toward `<= 500`-line modules, strict typing, unified logging, and `v10` standards |
| `architecture/backend-and-cli-excellence` | [Backend, API & CLI-First Excellence](architecture/backend-and-cli-excellence.md) | Async I/O, `shared/api_client/` ETag/rate-limit resilience, strict exception hygiene, and headless CLI debuggability |
| `architecture/ui-ux-and-demo-polish` | [UI/UX Token Design & Demo Mode](architecture/ui-ux-and-demo-polish.md) | `@faserf/tokens@10` (`oklch()`), `@faserf/*` UI kits, WCAG 2.2 AA, Playwright verification, and ephemeral demo modes |
| `quality/feature-audit-and-autopilot` | [Full-Stack Feature Audit & Milestone Autopilot](quality/feature-audit-and-autopilot.md) | Audit UI↔Backend↔Tests parity gaps and execute scoped, verified full-stack delivery milestones |
| `quality/clean-pr-and-contribution` | [Clean PR, Atomic Commits & Rebase Discipline](quality/clean-pr-and-contribution.md) | Single-responsibility branches, Protocol 413 Git safety, upstream rebase, and `faserf-hermes-agent[bot]` conventions |
| `devops/ci-workflows-and-local-preflight` | [CI Workflows, GHCR/Komodo & Local Preflight](devops/ci-workflows-and-local-preflight.md) | Thin `reusable-*.yml@v10` callers, Actions `@v7`/`@v9`, GHCR + Komodo deployment, and local `dell-worker` preflight |
| `docs/project-metadata-and-arc42` | [Agent Metadata & Manual arc42 Architecture Docs](docs/project-metadata-and-arc42.md) | Timestamp-free `AGENTS.md` / `project_manifest.json` / `project_connections.json` and `workflow_dispatch` arc42 docs |
| `homeassistant/ha-instance-operations` | [Home Assistant 2026.12+ Instance Operations](homeassistant/ha-instance-operations.md) | Backup-first live HA OS operations via `ssh ha` & `ha-api --compact`, tiered WAF dashboards, and repair SOPs |
| `homeassistant/new-ha-integration-or-addon` | [New Home Assistant Integration or Add-on](homeassistant/new-ha-integration-or-addon.md) | Build a 2026.12+ custom integration (`faserf-ha-templates`) or HA add-on (`faserf-addon-sdk`, `X-Forwarded-Prefix`) |

## Validation & Maintenance

Run `python3 scripts/validate_prompts.py` before committing changes under `prompts/`. Full architectural guidance lives in [Prompt Playbooks Guide](../docs/PROMPT_PLAYBOOKS.md) and [Agent Workflow Best Practices](../docs/recommendations/AGENT_WORKFLOW_BEST_PRACTICES.md).

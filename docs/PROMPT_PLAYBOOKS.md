---
title: Prompt Playbooks & Interactive Grill-Me Guide
sidebar:
  label: Prompt Playbooks
---

# Prompt Playbooks & Interactive `/grill-me` Guide (`v10`)

`FaserF/repo-template` is the single source of truth for agentic engineering prompts across the `@FaserF` ecosystem, superseding the archived `FaserF/AI-prompts` repository.

Every playbook in [`prompts/`](../prompts/README.md) replaces legacy *"NO INTERACTIVITY / IMMEDIATE EXECUTION"* one-shot prompts with two modern December 2026 (`v10`) invariants:

1. **Mandatory Adaptive `/grill-me` Intake:** Whether launched from `repo-template` or pasted manually into any AI IDE, the agent silently inspects codebase facts first and then interviews you in 1–2 concise rounds (`ask_question` with `(Recommended)` defaults) covering target repository, ownership delivery mode, scope, and playbook-specific trade-offs.
2. **Template-First Centralization (`FaserF/repo-template` SSoT):** Shared CI/CD workflows, design tokens (`@faserf/tokens@10`), UI kits (`@faserf/*`), Python/Go/Android/.NET SDKs, resilient HTTP clients (`shared/api_client/`), and agent governance are always built centrally in `FaserF/repo-template` rather than duplicated per repository:
   - **Repository Owner (`FaserF`):** Commit and push missing reusable capabilities directly to `FaserF/repo-template` `main`, then consume them downstream.
   - **External Contributors / Non-Owner Contexts:** Open a focused Pull Request against `FaserF/repo-template`, then reference it downstream.

---

## 3 Ways to Execute Playbooks

### 1. In-Chat via Antigravity Workspace Skill (Fastest Inside Agent Sessions)

When your workspace includes `FaserF/repo-template`, Antigravity automatically discovers [`packages/faserf-agy-suite/skills/prompt-playbooks/SKILL.md`](../packages/faserf-agy-suite/skills/prompt-playbooks/SKILL.md).

Simply ask in chat:

- *"Run a prompt playbook on `ShieldDNS`"*
- *"Use the `new-ha-integration-or-addon` playbook"*
- *"Run the full-stack feature audit playbook"*

The agent loads `fleet.yml` and `prompts/README.md`, presents Round 1 of `/grill-me` (`ask_question`), inspects the chosen repository, runs Round 2 for architecture trade-offs, and transitions into `/plan` and verified execution.

### 2. Terminal CLI Runner (`scripts/run_prompt.py`)

Run playbooks directly from the shell across any repository registered in `fleet.yml` or cloned alongside `repo-template`:

```bash
# 1. Browse all 10 consolidated playbooks
python3 scripts/run_prompt.py --list

# 2. Interactive terminal selector -> launches `agy` directly on target repo + repo-template
python3 scripts/run_prompt.py

# 3. Direct non-interactive launch into Antigravity CLI
python3 scripts/run_prompt.py \
  --playbook architecture/backend-and-cli-excellence \
  --repo AegisBot \
  --actor owner \
  --launch

# 4. Render a self-contained prompt for manual pasting or contributor PR mode
python3 scripts/run_prompt.py \
  --playbook quality/clean-pr-and-contribution \
  --repo smarthome-launcher \
  --actor contributor \
  --print-only
```

When `--launch` is selected, `run_prompt.py` invokes `agy --add-dir <repo-template> --add-dir <target-repo> --prompt-interactive "<rendered_prompt>"` so the agent can inspect **both** `FaserF/repo-template` (for upstreaming shared capabilities) and the target repository in one session.

### 3. Manual Copy-Paste (IDE & Tool Agnostic)

Open any Markdown file under [`prompts/<category>/<slug>.md`](../prompts/README.md) and paste its contents into Antigravity App/Web, Claude Code, Cursor, or Paseo. Every file begins with `## 1. Mandatory Interactive /grill-me Intake`, guaranteeing the exact same interactive repo/ownership/scope interview before any file edits occur.

---

## Consolidated Playbook Catalog (December 2026)

| Category | Playbook ID | Summary | Replaces Legacy `FaserF/AI-prompts` Files |
| :--- | :--- | :--- | :--- |
| **Scaffolding** | [`scaffolding/new-project`](../prompts/scaffolding/new-project.md) | Bootstrap a `v10` repository wired to presets, `reusable-*.yml@v10`, Renovate, and `fleet.yml` | `prompts/scaffolding/new_project.md` |
| **Scaffolding** | [`scaffolding/modernize-existing-project`](../prompts/scaffolding/modernize-existing-project.md) | Upgrade an existing codebase to `<= 500`-line modules, strict typing, unified logging, and `v10` toolchains | `prompts/scaffolding/existing_project.md`, `prompts/roles/standard_agent.md` |
| **Architecture** | [`architecture/backend-and-cli-excellence`](../prompts/architecture/backend-and-cli-excellence.md) | Async I/O, query tuning, `shared/api_client/` ETag/rate-limit resilience, and CLI-first headless debugging | `prompts/roles/backend_profi.md`, `prompts/tasks/cli_first_ai_auto_debug.md` |
| **Architecture** | [`architecture/ui-ux-and-demo-polish`](../prompts/architecture/ui-ux-and-demo-polish.md) | `@faserf/tokens@10` (`oklch()`), `@faserf/*` UI kits, WCAG 2.2 AA, Playwright audit, and ephemeral demo modes | `prompts/roles/ui_ux_profi.md`, `prompts/tasks/better_demo_mode.md` |
| **Quality** | [`quality/feature-audit-and-autopilot`](../prompts/quality/feature-audit-and-autopilot.md) | Trace UI↔Backend↔Test parity gaps and deliver scoped full-stack milestones | `prompts/tasks/check_all_features.md`, `prompts/tasks/ai_own_add_new_features.md`, `prompts/tasks/eat-sleap-code-repeat.md` |
| **Quality** | [`quality/clean-pr-and-contribution`](../prompts/quality/clean-pr-and-contribution.md) | Single-responsibility diffs, Protocol 413 Git safety, atomic commits, and upstream rebases | `prompts/tasks/prepare-clean-pull-request.md`, `prompts/rules/clean-code-and-pr-discipline.md`, `guides-for-humans/github-guidelines.md` |
| **DevOps** | [`devops/ci-workflows-and-local-preflight`](../prompts/devops/ci-workflows-and-local-preflight.md) | Thin `reusable-*.yml@v10` callers, Actions `@v7`/`@v9`, GHCR + Komodo stacks, and `dell-worker` preflight | `prompts/tasks/optimize_docker_github_workflows.md`, `prompts/tasks/local_ci_preflight.md`, `prompts/deployment/ghcr.io_release_preparation.md` |
| **Docs** | [`docs/project-metadata-and-arc42`](../prompts/docs/project-metadata-and-arc42.md) | Timestamp-free `AGENTS.md` / `project_manifest.json` / `project_connections.json` and manual `workflow_dispatch` arc42 docs | `prompts/tasks/generate_project_metadata.md`, `prompts/tasks/generate_project_documentation_ARC42.md` |
| **Home Assistant** | [`homeassistant/ha-instance-operations`](../prompts/homeassistant/ha-instance-operations.md) | Backup-first HA `2026.12+` live operations via `ssh ha`, `ha-api --compact`, and tiered WAF dashboards | `prompts/homeassistant/HA_Antigravity_Protocol.md`, `prompts/homeassistant/antigravity_setup_guide.md` |
| **Home Assistant** | [`homeassistant/new-ha-integration-or-addon`](../prompts/homeassistant/new-ha-integration-or-addon.md) | Build Platinum HA `2026.12+` custom integrations (`faserf-ha-templates`) or add-ons (`faserf-addon-sdk`) | `prompts/homeassistant/new_homeassistant_addon.md` |

> [!NOTE]
> Legacy governance rules (`prompts/rules/antigravity-general-rule.md`) are consolidated into [`AGENTS.md`](../AGENTS.md), and the obsolete Windows desktop process-killer (`scripts/antigravity_launcher.py`) was retired.

---

## Authoring & Validation Rules

All files in `prompts/` are enforced by [`scripts/validate_prompts.py`](../scripts/validate_prompts.py) and `tests/test_prompt_playbooks.py`:

1. **Location & Size:** Store playbooks at `prompts/<category>/<slug>.md` (`scaffolding`, `architecture`, `quality`, `devops`, `docs`, `homeassistant`), strictly `<= 500` lines (ideal `< 160` lines), with no binary assets in `prompts/`.
2. **Required YAML Frontmatter:** `id`, `title`, `category`, `summary`, `recommended_for`, and `replaces`.
3. **Mandatory Sections:** ``Mandatory Interactive `/grill-me` Intake``, `FaserF/repo-template` Template-First centralization rule, local `gh` CLI + external MCPHub MCP guidance, and `Verification Checklist`.
4. **Banned Legacy Anti-Patterns & Privacy:** `NO INTERACTIVITY`, `IMMEDIATE EXECUTION`, `Portainer`, personal domains, private/Tailscale IPs, and OS user-home directory paths fail validation immediately.

```bash
python3 scripts/validate_prompts.py
pytest tests/test_prompt_playbooks.py
```

For day-to-day operational patterns, tool routing, and upstreaming heuristics, read [Agent Workflow Best Practices & Recommendations](recommendations/AGENT_WORKFLOW_BEST_PRACTICES.md).

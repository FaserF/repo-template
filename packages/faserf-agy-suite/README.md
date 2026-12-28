<p align="center">
  <img src="assets/logo.svg" width="96" height="96" alt="FaserF AGY Suite logo" />
</p>

# FaserF AGY Suite (`faserf-agy-suite`)

One unified, modular, SSoT Antigravity plugin (v1.8.0) consolidating **`/autopilot` & `/quota-burn`**, **Autonomous Headless Auto-Compact**, **Vector Memory**, **Fleet/A2A Orchestration**, **Hybrid `/fswarm`**, **7+3 Pillar `/swarm-review` + 3-Lens Plan/Blind/Acceptance Audit**, **Ephemeral `.faserf-swarm/` Workspace & Project Briefs**, **Lifecycle Guardrail Hooks**, **Live Swarm Mission Control UI**, **OmniRoute Offload + Prompt Optimizer + Emergency Relay**, **Paseo/OpenCode**, **MCPHub (`$smart`) Proxy**, **Direct SSH**, **HA OIDC SSO (PKCE)**, **41 toggleable skills**, **10 specialist agents**, **unified rules**, **`@` Context Providers**, and **opt-out FaserF Dark/Light/OLED Themes**.

Full documentation: **[https://faserf.github.io/repo-template/docs/agy-suite/](https://faserf.github.io/repo-template/docs/agy-suite/)**

## Highlights

- **Live Swarm Mission Control & MCP App Settings UI (`ui://faserf-agy-suite/settings.html`)** — 8-tab SEP-1865 UI built directly from `@faserf/tokens` v11 (`build-suite-ui.mjs`), including **Swarm Mission Control** sub-views (read-only native `/swarm` observer, merged chronological Board feed, Members & isolated Worktree diffs, Interactive SVG Interaction Graph with timeline Replay, and live 3-lens review runs), **Logs & Issues**, live **Doctor**, SSH/Fleet CRUD, and HA OIDC SSO (CIMD + PKCE).
- **Lifecycle Hooks & Guardrails (`hooks.json`)** — `SessionStart` (topology + active workspace plan, SHA-256 brief freshness, local backlog, ADR/BDR index & opt-in 24h update alerts), `PreToolUse` (destructive git/root command guard + optional Phase 4 reviewer gate + vector-first nudge), `PostToolUse` (redacted command audit & test-run tagging), `PostInvocation` (deterministic `550 KB` transcript compaction watch), and `Stop` (diff shortcut/suppression & ADR/BDR `INDEX.md` gate with 2x loop-breaker + async pgvector sync).
- **Ephemeral Workspace, Project Brief & Worktree Isolation** — self-ignored `.faserf-swarm/` with atomic `prepare`/`status`/`archive` plan staging, stack detection, SHA-256 fingerprint freshness (`mark-fresh`), local `backlog.json`, and isolated git worktrees (`create`/`diff`/`apply`/`remove` with submodule & nested-repo safety).
- **3-Lens Review Pipeline & 4 Specialist Agents** — independent `plan`, `blind` (diff-only isolation incl. untracked files), and `acceptance` (plan + ADR/BDR + argv `--checks` + working-tree immutability guard) runners over unified Fleet (`omniroute`, `agx`, `hermes`) + CLI (`agy`, `claude`, `codex`) + HEAD-bound hybrid `/swarm` handoff chains, wired into `/swarm-review` Phase 5 with `verifier`, `blind-edge-hunter`, `acceptance-auditor`, and `doc-auditor`.
- **Unified Logging & Opt-In GitHub Issue Reporter** — mirrors `repo-template/shared/{logging,issue-reporter}` via `sync-shared-specs.mjs --check` (`suite_logger.py` ring buffer `250`, FE→BE bridge, secret/domain/IP redaction, `gh` CLI login + Device Flow / PAT, `ha-sentinel`-grade leak-guard, noise filtering, dedup, rate limiting & persistent retry outbox).
- **Hybrid `/fswarm` Orchestrator** — combines 1:1 native Antigravity `swarm` with parallel OmniRoute, Paseo, Hermes (MCPHub), and MCPHub-first remote A2A nodes; automatically switches to Zero-Host-Token DAG when local quota `< 15%` or Emergency Relay is active. Honest `local_flash` fallback reporting prevents silent fake-successes.
- **Universal `/swarm-review` (Official Swarm Pattern)** — modular archetype-aware 7+2 pillar review, efficiency/power, CI/coverage, live HA/Jellyfin ops, fix & verification orchestrator (`ui-ux-motion`, `security-guard`, `docs-readme`, `feature-parity`, `bugs-logic-flow`, `ci-tests-coverage`, `efficiency-power`, plus `ha-live-ops` & `jellyfin-live-ops`) with `swarm_pane`, `monitor` (stall cron), `verifier`, independent `final-reviewer`, CLI (`suite_cli.py review`), MCP tools, and GitHub Bot trigger (`reusable-swarm-review.yml`).
- **Opt-Out `repo-template` Auto-Scaffolding** — enabled by default (`modules.repo_scaffold.enabled: true`) with `suite_cli.py scaffold`, `suite_scaffold_repo`, Settings UI toggle, and lean rule in `rules/AGENTS.md`.
- **Dual-Mode Emergency Relay** — `/relay-omniroute`, `/relay-paseo`, `/relay-off` in-session relay + true zero-quota CLI (`suite_cli.py relay "<prompt>"`).
- **ToS-Safe OmniRoute Prompt Optimizer** — opt-out `PreInvocation` hook routing through `auto/fast` → `auto/smart` cascades to compress filler (optional caveman mode) while preserving every path, identifier, and constraint verbatim.
- **Autonomous `/autopilot` & `/quota-burn` + Headless Auto-Compact** — multi-hour zero-question wave engine (`>= 1h` min, `2h` default, `area:`/`module:`/`focus:` deep-focus modernization & feature expansion), Ultra last-% pacing (`1.0%` floor, 0 paid credits), MCPHub Infisical secrets (in-memory), PostgreSQL `pgvector` recall/dedup/learning, lightweight `security-guidance` & silent-failure checks, gated PR auto-merge, complex-epic Scrum proposals, circuit breaker, and wait-idle-compact-and-resume helper (`autopilot_compact.py`). See [docs/agy-suite/autopilot.md](https://faserf.github.io/repo-template/docs/agy-suite/autopilot/).
- **39+2 = 41 Toggleable Skills** — 23 recommended core ON (opt-out, incl. `/autopilot`, `/quota-burn`, `/fswarm`, `/swarm-review`, `/audit-docs`, `/project-setup`, `/simplify`, `/consolidate-memory`) and 18 specialized/ops/design/RE/benchmark/MCP/testing skills OFF by default (opt-in, incl. `mcp-builder` and `pict-test-designer`). Passive reference skills (`python-quality`, `security-and-guardrails`) use `disable-slash-command: true`. Planning, TDD, systematic debugging, verification, code review, and worktrees are delegated to the companion **[`obra/superpowers`](https://github.com/obra/superpowers)** plugin.
- **agy CLI `statusLine`** — compact 1-line status bar via `python3 scripts/suite_cli.py statusline`.
- **Cross-Platform SSoT Sync** — export skills & platform-adapted `AGENTS.md` to **OpenCode**, **Paseo**, and **Kilo Code** with built-in self-routing loop prevention (`scripts/sync_platforms.py`).
- **MCPHub Proxy + Direct SSH** — configure once via Settings UI / CLI / env vars; no hardcoded tokens in global `mcp_config.json`.
- **Opt-Out FaserF Themes** — `faserf-dark`, `faserf-light`, and `faserf-oled` enabled by default and cleanly removable with one toggle.

## Quick Start

```bash
# Check status, live doctor, logs, or opt-in GitHub issue reporter
python3 scripts/suite_cli.py status
python3 scripts/suite_cli.py doctor
python3 scripts/suite_cli.py logs list --limit 20
python3 scripts/suite_cli.py issues status
python3 scripts/suite_cli.py issues preview
python3 scripts/suite_cli.py statusline

# Plan or dry-run hybrid /fswarm (auto-switches to zero_host_dag below 15% quota)
python3 scripts/suite_cli.py fswarm plan "Update HA integration diagnostics; Triage OmniRoute logs"
python3 scripts/suite_cli.py fswarm run "Refactor helper; Audit CI workflow" --dry-run

# Run universal 7+3 pillar /swarm-review planner or 3-lens blind/acceptance reviews
python3 scripts/suite_cli.py review plan . --pillars all --mode autopilot
python3 scripts/suite_cli.py review run . --pillars all --mode audit-only --format markdown --dry-run
python3 scripts/suite_cli.py lens-review blind --cwd . --dry-run
python3 scripts/suite_cli.py lens-review acceptance --cwd . --dry-run

# Ephemeral workspace plan, project brief freshness, local backlog, worktrees & live observer
python3 scripts/suite_cli.py workspace status --cwd .
python3 scripts/suite_cli.py project status --cwd .
python3 scripts/suite_cli.py worktree list --cwd .
python3 scripts/suite_cli.py observer --cwd .
python3 scripts/suite_cli.py recap --cwd .
python3 scripts/suite_cli.py update status

# Plan opt-out repo-template scaffolding for a new repository
python3 scripts/suite_cli.py scaffold plan my-new-app --type python

# Verify synced SharedSpecs, generated theme, and @faserf/tokens v11 UI
node scripts/sync-shared-specs.mjs --check
node scripts/generate-agy-theme.mjs --check
node scripts/build-suite-ui.mjs --check

# Toggle opt-out theme or individual skills
python3 scripts/suite_cli.py theme disable
python3 scripts/suite_cli.py skills disable docker-komodo-ops
python3 scripts/suite_cli.py skills reset-defaults

# Enable lossless OmniRoute Prompt Optimizer
python3 scripts/suite_cli.py config set modules.prompt_optimizer.enabled true

# Sign in via HA OIDC SSO (PKCE Web Login)
python3 scripts/suite_cli.py auth login --issuer https://auth.example.com --client-id <id>

# Zero-quota Emergency Relay
python3 scripts/suite_cli.py relay --target omniroute "Summarize the last test failure"

# Direct SSH across nodes
python3 scripts/suite_cli.py ssh hosts
python3 scripts/suite_cli.py ssh exec primary-vm "uptime"

# Sync SSoT skills & rules to OpenCode / Paseo / Kilo
python3 scripts/suite_cli.py sync-platforms --platform paseo --target ~/.config/paseo
```

## Documentation Sub-Pages

- [Overview & Install](https://faserf.github.io/repo-template/docs/agy-suite/)
- [`/autopilot` & `/quota-burn`](https://faserf.github.io/repo-template/docs/agy-suite/autopilot/)
- [OSS Plugin & Tool Comparison](https://faserf.github.io/repo-template/docs/agy-suite/oss-comparison/)
- [Configuration, Settings UI & Auth](https://faserf.github.io/repo-template/docs/agy-suite/configuration/)
- [Examples & Workflows](https://faserf.github.io/repo-template/docs/agy-suite/examples/)
- [Skills Catalog (41 Toggleable)](https://faserf.github.io/repo-template/docs/agy-suite/skills/)
- [Architecture & Security](https://faserf.github.io/repo-template/docs/agy-suite/architecture/)
- [Migration from Legacy Plugins](https://faserf.github.io/repo-template/docs/agy-suite/migration/)

---
name: fswarm
description: Token-efficient hybrid swarm orchestrator combining native AGY swarm with OmniRoute, Paseo, Hermes, and remote A2A nodes.
---

# Hybrid `/fswarm` Orchestrator

Use `/fswarm` when a goal benefits from parallel execution across local workspace workers **and** low-cost external fleet backends (OmniRoute, Paseo via MCPHub, Hermes specialists via MCPHub, and remote `antigravity-headless` A2A nodes). All node names, wake tools, Paseo providers, Hermes tools, and profile mappings are **100% configurable** in `config.json` (`modules.fswarm` and `services.fleet_nodes`) or the **Swarm & Fleet** settings tab.

## 1. Plan & Detect Execution Mode

Run the planner first (zero host tokens spent on probing):

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm plan "<goal>"
```

Or call the MCP tool `suite_fswarm_plan(goal="<goal>")`.

The planner selects one of two modes automatically:

- **`hybrid_native_swarm`** (default when local quota >= 15% and Emergency Relay is `off`):
  - Load the builtin `swarm_pane` skill first, call `swarm(action="title", title="...")`, write `plan.json` (from `swarm_pane_plan` via `suite_swarm_pane_write` / `suite_cli.py review pane`), and add native `swarm` workers (`workspace="share"` for parallel edits in current repo, `"inherit"` for readers/verifiers/external repos) for items in `native_swarm_tasks`.
  - On quota/capacity exhaustion, hot-swap with `swarm(action="model", ...)` using `model_hotswap.fallback_ladder` instead of killing and re-adding workers.
  - Open the live Swarm UI board with `/swarm board` (default shortcut `alt+s`).
  - Simultaneously execute `external_tasks` via `suite_fswarm_dispatch` (or delegate to the `fswarm-bridge` `flash_lite` subagent) so external work costs near-zero host quota.
- **`zero_host_dag`** (automatic when local quota `< 15%` or Emergency Relay is `omniroute`/`paseo`):
  - **Skip** native `swarm` completely to protect host quota.
  - Dispatch 100% of subtasks through `suite_fswarm_dispatch(goal="<goal>")`.

## 2. Auto-Wake, Guards & Fallback Cascade

- **Domain routing (word-boundary regexes, EN + DE, configurable node `domains`/`capabilities`)**:
  - Home Assistant / add-ons / integrations -> `remote_a2a` (configured `ha` node) -> `paseo` -> `hermes` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Docker / Gradle / heavy builds -> `remote_a2a` (configured `heavy`/`worker` node) -> `paseo` -> `hermes` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Infra / containers / wiki / maintenance -> `hermes` (configured `hermes_tool` + `hermes_profiles`, optional `hermes_rag_tool` fallback on `profile_unknown`) -> `remote_a2a` (configured `infra`/`primary` node) -> `omniroute` (`auto/smart`) -> `local_flash`.
  - Async repo coding -> `paseo` (MCPHub-first `paseo-create_agent` using configured `paseo_provider`, REST fallback) -> `remote_a2a` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Logs / triage / reviews / docs -> `omniroute` (`auto/fast`) -> `hermes` -> `local_flash`.
- **Headroom guard**: Enforces RAM (`>= 4096 MB` heavy / `>= 512 MB` normal), `quota_exhausted`, and CPU block only when busy (`agents_running > 0` and `cpu_load_pct >= 90`) or `load_1m > max_load_ratio * cpu_count` (default `4.0`).
- **Approval gate**: Nodes with `require_approval: true` (or matching configured `approval_keywords`) are blocked until explicitly approved (`approved=true`).
- **Circuit breaker**: Thread-safe; 2 consecutive failures on a backend trip it for the current run and immediately jump to the next fallback.

## 3. Monitor & Live Selftest

- Status: `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm status` or `suite_fswarm_status()`.
- Non-destructive live selftest: `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm selftest` or `suite_fswarm_selftest()`.
- Structured 6-pillar full-repo audit/fix/verify/final-review preset: use **`/swarm-review`** (`suite_cli.py review plan|run` / `suite_swarm_review_*`).

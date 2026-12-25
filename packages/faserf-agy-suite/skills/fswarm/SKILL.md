---
name: fswarm
description: Token-efficient hybrid swarm orchestrator combining native AGY swarm with OmniRoute, Paseo, Hermes, and remote A2A nodes.
---

# Hybrid `/fswarm` Orchestrator

Use `/fswarm` when a goal benefits from parallel execution across local workspace workers **and** low-cost external fleet backends (OmniRoute, Paseo via MCPHub, Hermes specialists via MCPHub, and remote `antigravity-headless` A2A nodes).

## 1. Plan & Detect Execution Mode

Run the planner first (zero host tokens spent on probing):

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm plan "<goal>"
```

Or call the MCP tool `suite_fswarm_plan(goal="<goal>")`.

The planner selects one of two modes automatically:
- **`hybrid_native_swarm`** (default when local quota >= 15% and Emergency Relay is `off`):
  - Load the builtin `swarm_pane` skill first, call `swarm(action="title", title="...")`, and add native `swarm` workers (`workspace="share"` for parallel edits, `"inherit"` for readers/verifiers) for items in `native_swarm_tasks`.
  - Simultaneously execute `external_tasks` via `suite_fswarm_dispatch` (or delegate to the `fswarm-bridge` `flash_lite` subagent) so external work costs near-zero host quota.
- **`zero_host_dag`** (automatic when local quota `< 15%` or Emergency Relay is `omniroute`/`paseo`):
  - **Skip** native `swarm` completely to protect host quota.
  - Dispatch 100% of subtasks through `suite_fswarm_dispatch(goal="<goal>")`.

## 2. Auto-Wake, Guards & Fallback Cascade

- **Domain routing (word-boundary regexes, EN + DE)**:
  - Home Assistant / add-ons / integrations -> `remote_a2a` (`ha`, auto-wakes via `agy-fleet-agy_fleet_wake_node`) -> `paseo` -> `hermes` (`smarthome-media`) -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Docker / Gradle / heavy builds -> `remote_a2a` (`dell`, auto-wakes via `compute-workers-worker_wake_dell`) -> `paseo` -> `hermes` (`code-architect`) -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Infra / Komodo / Wiki / maintenance -> `hermes` (`infra-ops`, synchronous, no Telegram mirror) -> `remote_a2a` (`oracle`) -> `omniroute` (`auto/smart`) -> `local_flash`.
  - Async repo coding -> `paseo` (MCPHub-first `paseo-create_agent`, default `kilo/omniroute/coding-cascade`, REST fallback) -> `remote_a2a` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Logs / triage / reviews / docs -> `omniroute` (`auto/fast`) -> `hermes` (`qa-inspector`) -> `local_flash`.
- **Headroom guard**: Enforces RAM (`>= 4096 MB` heavy / `>= 512 MB` normal), `quota_exhausted`, and CPU block only when busy (`agents_running > 0` and `cpu_load_pct >= 90`) or `load_1m > max_load_ratio * cpu_count` (default `4.0`).
- **Approval gate**: Workstations/Gaming PC nodes (`requires_approval: true`) are blocked until the user explicitly approves (`approved=true`).
- **Circuit breaker**: Thread-safe; 2 consecutive failures on a backend trip it for the current run and immediately jump to the next fallback.

## 3. Monitor & Live Selftest

- Status: `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm status` or `suite_fswarm_status()`.
- Non-destructive live selftest: `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm selftest` or `suite_fswarm_selftest()`.

---
name: fswarm
description: Token-efficient hybrid swarm orchestrator combining native AGY swarm with OmniRoute, Paseo, Hermes, and remote A2A nodes.
---

# Hybrid `/fswarm` Orchestrator

Use `/fswarm` when a goal benefits from parallel execution across local workspace workers **and** low-cost external fleet backends (OmniRoute, Paseo, Hermes via MCPHub, and remote `antigravity-headless` A2A nodes).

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

- **Domain routing**:
  - Home Assistant / add-ons / integrations -> `remote_a2a` (`ha`, auto-wakes sleeping add-on when RAM >= 512 MB & CPU < 90%) -> `paseo` -> `hermes` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Docker / Gradle / heavy builds -> `remote_a2a` (`dell`, auto-wakes if RAM >= 4096 MB) -> `paseo` -> `hermes` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Infra / Komodo / Wiki / RAG -> `hermes` -> `remote_a2a` (`oracle`) -> `omniroute` (`auto/smart`) -> `local_flash`.
  - Async repo coding -> `paseo` -> `remote_a2a` -> `omniroute` (`auto/coding`) -> `local_flash`.
  - Logs / triage / reviews / docs -> `omniroute` (`auto/fast`) -> `hermes` -> `local_flash`.
- **Approval gate**: Workstations/Gaming PC nodes (`requires_approval: true`) are blocked until the user explicitly approves (`approved=true`).
- **Circuit breaker**: 2 consecutive transport failures on a backend trip it for the current run and immediately jump to the next fallback.

## 3. Monitor & Summarize

Check run history with `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm status` or `suite_fswarm_status()`, integrate verified edits, and report concise results.

---
name: fswarm
description: Token-efficient 5-backend hybrid swarm orchestrator combining AGY native swarm with AGX, OmniRoute, Paseo, Hermes, and remote A2A nodes.
---

# Hybrid `/fswarm` Orchestrator (v1.5 — 5-Backend + 100% Official Swarm Parity)

Use `/fswarm` when a goal benefits from parallel execution across **5 intelligent backends** — **AGX** (Gemini Web pool), **AGY** (native `swarm` & remote `antigravity-headless` A2A nodes), **OmniRoute** (multi-model cascade), **Paseo** (async repo coding agents), and **Hermes** (domain specialists & RAG) — maximizing result quality while minimizing AGY host token burn.

All node names, wake tools, Paseo providers, AGX tools, Hermes tools, and profile mappings are **100% configurable** in `config.json` (`modules.fswarm`, `services.fleet_nodes`, `services.agx_url`) or the **Swarm & Fleet** settings tab.

## 1. Plan & Execution Modes

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm plan "<goal>"
```

Or call MCP tool `suite_fswarm_plan(goal="<goal>")`.

- **`hybrid_native_swarm`** (default when local quota >= 15% and Emergency Relay is `off`):
  - Load builtin `swarm_pane`, call `swarm(action="title", title="...")`, write `plan.json` via `suite_swarm_pane_write` / `suite_cli.py review pane`, and spawn native `swarm` workers for `native_swarm_tasks` (`workspace="share"` for parallel edits, `"inherit"` for readers/verifiers/external repos, `"branch"` for isolated clones).
  - Supports **100% Official Google Antigravity `swarm` features** first-class in both native and external tasks:
    - `tasks`: sharded fan-out (`<id>-1..k`) with disjoint slice focus
    - `n`: homogeneous parallel copies (`<id>-1..n`)
    - `fork`: context inheritance (`"coordinator"` or member name + optional `fork_context`)
    - `workspace`: `inherit` | `share` | `branch`
    - `model`: hot-swap ladder (`swarm(action="model", ...)` and OmniRoute model cascade) instead of `kill` + `add`
    - `swarm_pane`: live `plan.json` sync + `screenshot_timeline` convention
    - `monitor`: 3-min stall watchdog brief (`swarm_monitor`)
  - Simultaneously dispatch `external_tasks` via `suite_fswarm_dispatch` (or `fswarm-bridge` `flash_lite` subagent).
- **`zero_host_dag`** (automatic when local quota `< 15%` or Emergency Relay is active, or via `--fswarm-mode zero_host_dag`):
  - **Skips** native `swarm` completely to protect host quota.
  - Routes 100% of subtasks across `agx`, `omniroute`, `paseo`, `hermes`, and `remote_a2a`.
  - When `modules.fswarm.strict_zero_host: true`, even `local_flash` fallback entries are stripped so zero host fallback occurs silently.

## 2. 5-Backend Intelligent Routing & Quality Guard

| Domain | Primary -> Fallback Cascade | Token Strategy |
| :--- | :--- | :--- |
| `ha` / `heavy` | `remote_a2a` -> `paseo` -> `hermes` -> `agx` -> `omniroute` -> `local_flash` | Offload builds/HA ops to remote nodes |
| `coding` | `paseo` -> `remote_a2a` -> `agx` -> `omniroute` -> `hermes` -> `local_flash` | Async coding agents + multi-file edits |
| `security` | `hermes` -> `agx` -> `omniroute` -> `paseo` -> `local_flash` | Defensive static-review framing + specialist |
| `infra` | `hermes` -> `remote_a2a` -> `agx` -> `omniroute` -> `local_flash` | Infra specialist + RAG fallback |
| `research` | `agx` -> `omniroute` -> `hermes` -> `paseo` -> `local_flash` | Deep reasoning on Gemini Web pool |
| `docs` | `omniroute` (`auto/fast`) -> `agx` -> `hermes` -> `paseo` -> `local_flash` | Ultra-fast cheap docs/CI checks |
| `local` | `native_swarm` -> `paseo` -> `agx` -> `omniroute` -> `hermes` -> `local_flash` | Local AGY when quota permits |

- **Quality Guard (`quality_guard: true`):** Automatically rejects empty outputs, safety refusals, no-filesystem-access deflections, and error-JSON envelopes — triggering immediate model hot-swap (OmniRoute `auto/smart` -> `auto/coding` -> `auto/fast`) and backend fallback instead of falsely reporting `ok: true`.
- **Headroom & Approval Guards:** Enforces RAM (`>= 4096 MB` heavy / `>= 512 MB` normal), `quota_exhausted`, busy-CPU load ratio, and explicit approval gates on `require_approval: true` nodes / `approval_keywords`.
- **Token-Saving Telemetry:** Every dispatch reports `routing_summary` (`by_backend` + `agy_host_offload_pct`).

## 3. Monitor & Live Selftest

- Status: `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm status` or `suite_fswarm_status()`.
- Live selftest: `python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fswarm selftest` or `suite_fswarm_selftest()`.
- Structured 7+2 pillar repo review preset: **`/swarm-review`** (`suite_cli.py review plan|run`).

---
name: fleet
description: Check live fleet node health, hardware headroom, running sessions, quota availability, and A2A AgentCards across Antigravity Headless nodes.
---

# /fleet — Node Status & A2A Discovery

Unified replacement for legacy `agy-fleet` and `faserf-agy-offload` fleet skills.

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet status
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet route "<task summary>"
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet compact --session <session_id>
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" offload fleet status
```

## Operational Guardrails

- **Domain affinity:** Route Home Assistant `/config`/addon/Supervisor tasks to HA nodes, heavy Docker/Gradle/pytest/multi-repo builds to the highest-RAM idle worker, and quick (`<5m`) checks locally or to the lightest online node.
- **Approval gate:** Require explicit user approval before dispatching to personal workstations, physical mobile devices, or GPU tasks.
- **RAM & battery guards:** Avoid nodes with `ram_free_mb < 512` or `on_battery` with `battery_pct < 25`.
- **Self-deadlock guard:** Never dispatch synchronously into an actively running session ID unless `--allow-busy-fork` is explicitly requested.
- **Context compaction:** Compact idle sessions reaching `>= modules.fleet.auto_compact_pct` (default `75%`) via `fleet compact --session <id>`.

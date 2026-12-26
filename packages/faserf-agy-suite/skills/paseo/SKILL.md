---
name: paseo
description: Discover, spawn, monitor, and stop autonomous coding sessions via Paseo and OpenCode, or hand off via ACP.
---

# /paseo — Paseo & OpenCode Delegation

Unified replacement for legacy `agy-fleet` and `faserf-agy-offload` Paseo skills.

`fleet paseo` checks MCPHub (`paseo-list_hosts`) when configured, plus `services.paseo_url`, `PASEO_URL`, and `PASEO_HOSTS_FILE` (default `/data/paseo_hosts.json`) without printing raw tokens.

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet paseo
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" offload paseo list
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" offload paseo spawn --repo owner/repo --prompt "Fix failing unit test"
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" offload paseo status --id <agent_id>
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" offload paseo stop --id <agent_id>
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" offload opencode run --prompt "Audit error handling in src/"
```

- Record the returned `id` and avoid serial polling loops in the main context.
- Never self-delegate back to `paseo` when running inside Paseo (`platform == "paseo"`).

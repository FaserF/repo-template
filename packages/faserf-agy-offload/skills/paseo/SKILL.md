---
name: paseo
description: Delegate, monitor, and stop autonomous coding sessions via Paseo and OpenCode (scripts/offload_cli.py paseo|opencode), or hand off via ACP.
---

# Paseo & OpenCode Delegation

Requires `PASEO_URL` (optional `PASEO_TOKEN` and `OPENCODE_URL`).

```bash
python3 scripts/offload_cli.py paseo list
python3 scripts/offload_cli.py paseo spawn --repo owner/repo --prompt "Fix failing test in auth module"
python3 scripts/offload_cli.py paseo status --id <agent_id>
python3 scripts/offload_cli.py paseo stop --id <agent_id>
python3 scripts/offload_cli.py opencode run --prompt "Audit error handling in src/"
python3 scripts/offload_cli.py opencode status --id <session_id>
```

- Record returned `id`, avoid serial polling loops in the main context, and verify diffs/tests before merging.
- For cross-runtime ACP handoffs, pass compact task specs + acceptance criteria only.

---
name: delegate
description: Route and dispatch coding or Home Assistant tasks to the best available Antigravity Headless node.
---

# /delegate

1. Choose the best node using domain affinity, RAM guard, battery limits, and approval keywords:

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet route "<task summary>"
```

2. If the selected node or task targets a personal GPU/workstation, stop and request explicit user approval first.
3. Dispatch approved work (`--url` defaults to `http://127.0.0.1:7681`; never target a running session unless `--allow-busy-fork` is explicitly requested):

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet dispatch \
  --url "<selected_url>" \
  --prompt "<concise prompt>" \
  --auto-compact-pct 75
```

4. Compact idle sessions over 75% context:

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" fleet compact --url "<selected_url>" --session "<session_id>"
```

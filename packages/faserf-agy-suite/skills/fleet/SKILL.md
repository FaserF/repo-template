---
name: fleet
description: Check live fleet node health, hardware headroom, running sessions, quota availability, and A2A AgentCards across Antigravity Headless nodes.
---

# /fleet — Node Status & A2A Discovery

Unified replacement for `agy-fleet` and `faserf-agy-offload` fleet skills.

```bash
python3 scripts/suite_cli.py fleet status
python3 scripts/suite_cli.py fleet route "<task summary>"
python3 scripts/suite_cli.py offload fleet status
```

- Route heavy Docker, Gradle, or multi-repo builds to the highest-RAM idle worker.
- Route quick (<5m) checks locally or to the lightest online node.
- Suggest `/compact` when any idle session exceeds `modules.fleet.auto_compact_pct` (default `75%`).

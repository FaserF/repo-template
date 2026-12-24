---
name: fleet
description: Check live fleet node health, query A2A AgentCards/JSON-RPC 2.0, and pick the best worker node for coding or heavy builds.
---

# Fleet & A2A Dispatch

Configure nodes via `FLEET_NODES_JSON` (JSON array of `{"name","url","role"}` objects).

```bash
python3 scripts/offload_cli.py fleet status
python3 scripts/offload_cli.py fleet a2a --url https://node.example.com --method message/send --params '{"text":"ping"}'
```

- Route heavy Docker/Gradle/multi-repo work to the highest-RAM idle worker.
- Route quick (<5m) checks locally or to the lightest online node.

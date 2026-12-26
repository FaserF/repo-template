---
name: relay
description: Toggle Dual-Mode Emergency Quota Relay (OmniRoute / Paseo) or run the lossless OmniRoute Prompt Optimizer cascade (auto/fast -> auto/smart).
---

# /relay — Emergency Relay & Prompt Optimizer

## In-Session Relay Mode (Minimal Host Token Usage)

```bash
python3 scripts/suite_cli.py relay --set-mode omniroute
python3 scripts/suite_cli.py relay --set-mode agx
python3 scripts/suite_cli.py relay --set-mode paseo
python3 scripts/suite_cli.py relay --set-mode off
```

Slash shortcuts recognized by `hook_pre_invocation.py`: `/relay-omniroute`, `/relay-agx`, `/relay-paseo`, `/relay-off`.

## True Zero-Quota CLI Fallback (Quota = 0)

```bash
python3 scripts/suite_cli.py relay --target omniroute "Finish the failing pytest fix summary"
python3 scripts/suite_cli.py relay --target paseo "Run tests and open a PR"
```

## Lossless OmniRoute Prompt Optimizer (ToS-Safe PreInvocation Hook)

```bash
python3 scripts/suite_cli.py config set modules.prompt_optimizer.enabled true
python3 scripts/suite_cli.py optimize "Please carefully check why my build fails in src/app.py" --force
```

Uses only `auto/*` or `smart/*` OmniRoute router cascades, preserves every path/identifier/flag verbatim, and falls back instantly to passthrough on timeout.

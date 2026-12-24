---
title: "Migration from Legacy Plugins"
description: "How to migrate from faserf-agy-memory, agy-fleet, faserf-agy-offload, and faserf-agy-theme to faserf-agy-suite and remove duplicates."
---

# Migration Guide

`faserf-agy-suite` replaces all four legacy plugins and consolidates standalone manual rules/skills:

| Legacy Plugin / Asset | New Location inside `faserf-agy-suite` |
|---|---|
| `faserf-agy-memory` | `modules.memory` + `skills/vector-memory` + unified `PreInvocation` / `PreToolUse` / `Stop` hooks |
| `agy-fleet` | `modules.fleet` + `skills/{fleet,delegate,paseo,a2a}` + `agents/fleet-dispatcher.md` |
| `faserf-agy-offload` | `modules.offload` + `modules.relay` + `skills/{offload,omniroute,paseo,relay}` + `agents/offload-router.md` |
| `faserf-agy-theme` | `modules.theme` (opt-out!) + `themes/` + `cli/` + `assets/` + `scripts/*.mjs` |
| Hardcoded `mcphub` in global `mcp_config.json` | `suite_mcphub_call` proxy configured in Settings UI / `auth.local.json` / env vars |
| Standalone `~/.gemini/config/rules/{github-and-api,repo-template-standards,token-guard}.md` | Consolidated `rules/AGENTS.md` |

## Cleanup Commands

Remove old duplicate directories on any Linux/macOS host:

```bash
rm -rf ~/.gemini/config/plugins/{faserf-agy-memory,agy-fleet,faserf-agy-offload,faserf-agy-theme}
```

On Windows PowerShell:

```powershell
"faserf-agy-memory","agy-fleet","faserf-agy-offload","faserf-agy-theme" | ForEach-Object {
  Remove-Item -Recurse -Force "$env:USERPROFILE\.gemini\config\plugins\$_" -ErrorAction SilentlyContinue
}
```

In `antigravity-headless` Docker / HA Add-on, `setup-agy-governance.sh` automatically removes legacy directories, installs `faserf-agy-suite`, and maps add-on options into `config.json`.

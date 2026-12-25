---
name: suite-settings
description: Open the interactive FaserF AGY Suite Settings UI (MCP App) or configure modules, HA OIDC SSO, MCPHub, OmniRoute, Paseo, Prompt Optimizer, Emergency Relay, SSH hosts, skills, and opt-out themes via CLI.
---

# FaserF AGY Suite Settings (`/suite-settings`)

## 1. Interactive UI (Desktop)

Call the `open_suite_settings` MCP tool (server `faserf-agy-suite-mcp`) or open **FaserF AGY Suite** from the side pane (`+`) or sidebar.

## 2. CLI (Headless / Docker / Terminal)

```bash
python3 scripts/suite_cli.py status
python3 scripts/suite_cli.py config set modules.prompt_optimizer.enabled true
python3 scripts/suite_cli.py theme disable          # Opt-out of FaserF themes
python3 scripts/suite_cli.py theme enable
python3 scripts/suite_cli.py skills disable docker-komodo-ops
python3 scripts/suite_cli.py skills enable docker-komodo-ops
python3 scripts/suite_cli.py skills reset-defaults
python3 scripts/suite_cli.py auth login --issuer https://auth.example.com --client-id <id>
python3 scripts/suite_cli.py auth set-service mcphub --url https://mcphub.example.com/mcp/\$smart --token-stdin
python3 scripts/suite_cli.py auth status
```

All personal URLs, tokens, and OIDC credentials stay strictly in `~/.gemini/config/faserf-agy-suite/auth.local.json` and `config.json`.

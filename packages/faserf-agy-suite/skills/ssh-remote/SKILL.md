---
name: ssh-remote
description: Discover SSH host aliases from config.json and ~/.ssh/config and run unified commands via direct SSH or MCPHub-first transport across all servers.
---

# /ssh-remote — Unified Direct SSH & MCPHub Remote Execution

Works alongside MCPHub (`$smart`) so every node reaches every other node consistently.

```bash
python3 scripts/suite_cli.py ssh hosts
python3 scripts/suite_cli.py ssh exec primary-vm "uptime"
python3 scripts/suite_cli.py ssh exec build-worker "df -h /"
python3 scripts/suite_cli.py ssh exec ha "ha core info"
```

- Hosts marked `require_approval: true` (e.g., personal GPU workstations) require explicit user confirmation and `--approved`.
- Switch default preference via `modules.fleet.prefer_transport` (`mcphub-first` | `ssh-first`) in Settings UI.
- Also available as MCP tools `suite_ssh_hosts` / `suite_ssh_exec` and `@ssh` context provider.

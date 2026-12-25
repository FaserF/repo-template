---
name: ssh-remote
description: Discover SSH host aliases from config.json and ~/.ssh/config and run unified commands via direct SSH or MCPHub-first transport across all servers.
---

# /ssh-remote — Unified Direct SSH & MCPHub Remote Execution

Works alongside MCPHub (`$smart`) so every node reaches every other node consistently.

```bash
python3 scripts/suite_cli.py ssh hosts
python3 scripts/suite_cli.py ssh exec primary-vm "uptime" --timeout 30
python3 scripts/suite_cli.py ssh exec build-worker "df -h /"
python3 scripts/suite_cli.py ssh push-dir primary-vm ./local_dir /remote/dir --timeout 60
python3 scripts/suite_cli.py ssh exec ha "ha core info"
```

- Hosts use anti-hang SSH flags (`-n`, `BatchMode=yes`, `ConnectTimeout`, `ServerAliveInterval`, `ServerAliveCountMax`, explicit process kill on timeout) so stalled TCP handshakes never leave hung background tasks.
- Configure `fallback_hosts` (e.g., `["primary-vm-wan"]`), `mcphub_tool`, `connect_timeout_s`, and `retries` in `config.json` (or Settings UI) for automatic retries and bidirectional `mcphub-first` ↔ `ssh-first` failover. Only transport errors (`255` / timeout) trigger retries or failover; remote command exit codes `1..254` return immediately.
- Hosts marked `require_approval: true` (e.g., personal GPU workstations) require explicit user confirmation and `--approved`.
- Switch default preference via `modules.fleet.prefer_transport` (`mcphub-first` | `ssh-first`) in Settings UI.
- Also available as MCP tools `suite_ssh_hosts` / `suite_ssh_exec` and `@ssh` context provider.

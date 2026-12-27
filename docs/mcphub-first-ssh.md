---
title: MCPHub-First Remote & SSH Strategy
sidebar:
  label: MCPHub-First SSH
---

All `@FaserF` repositories and Antigravity headless nodes follow an **MCPHub-first, Infisical-backed, native-SSH-fallback** strategy for remote host execution and external tooling.

## Core Principles

1. **MCPHub First:** Prefer MCPHub tools (`$MCPHUB_URL` with `Authorization: Bearer $MCPHUB_TOKEN`) whenever they reduce token overhead, centralize auth, or reuse persistent worker connections (`compute-workers`, `notebook-worker`, `agy-fleet`, `smarthome-launcher`, `home-assistant`).
2. **Infisical SSoT:** Never hardcode credentials or edit `.env` files with raw tokens. Pass secrets via environment variables or `infisical run -- ...` / `MCPHUB_USE_INFISICAL=true`.
3. **Native SSH Fallback:** Keep local SSH aliases (`dell-worker`, `oracle-vm`, `ha`, `latitude-worker`) working as a fallback whenever MCPHub is unreachable, unmapped, or returns a transport error.
4. **Zero-Loss Token Compaction:** Compact verbose remote stdout/stderr by preserving head lines, tail lines, exit codes, errors/warnings/tracebacks, and diff headers (`diff --git`, `@@`). Always write full uncompacted output to a temp `.raw` file and emit its path for recovery.

## Centralized Runner (`scripts/mcphub_remote.py`)

```bash
# Run on a worker via MCPHub first, falling back to native SSH on transport failure
python3 scripts/mcphub_remote.py exec dell "pytest -q"

# Pass secrets via Infisical without exporting raw tokens
MCPHUB_USE_INFISICAL=true python3 scripts/mcphub_remote.py exec notebook "Get-Process"

# Compact arbitrary verbose command output while preserving errors + .raw recovery path
some-verbose-command | python3 scripts/mcphub_remote.py compact
```

### Environment Variables

| Variable | Default | Purpose |
| :--- | :--- | :--- |
| `MCPHUB_URL` | `""` | MCPHub Streamable HTTP endpoint (e.g. `/mcp/$smart`) |
| `MCPHUB_TOKEN` | `""` | Bearer token for MCPHub |
| `MCPHUB_USE_INFISICAL` | `false` | Fetch `MCPHUB_URL`/`MCPHUB_TOKEN` via `infisical secrets get` when unset |
| `MCPHUB_REMOTE_HOST_MAP_JSON` | built-in | Override or extend host → MCPHub tool / SSH alias mappings |
| `MCPHUB_COMPACT_MAX_LINES` | `60` | Line threshold before smart compaction activates |
| `MCPHUB_COMPACT_MAX_CHARS` | `4000` | Character budget before smart compaction activates |

### Default Logical Host Routes

- `dell` / `dell-worker` → `compute-workers-dell_host_exec` → fallback `ssh dell-worker`
- `notebook` / `latitude` / `latitude-worker` → `notebook-worker-notebook_host_exec` → fallback `ssh latitude-worker`
- `oracle` / `oracle-vm` → fallback `ssh oracle-vm` (override via `MCPHUB_REMOTE_HOST_MAP_JSON` when an Oracle exec tool is registered)
- `ha` / `home-assistant` → fallback `ssh ha` (prefer HA MCPHub tools / `ha-api` for state, logs, and service calls)

## Related Standards

- [Standardized Opt-In MCP Server Architecture](mcp-server-standard.md)
- [GitHub CLI Standard](github-cli.md)
- [Unified Logging](logging.md)

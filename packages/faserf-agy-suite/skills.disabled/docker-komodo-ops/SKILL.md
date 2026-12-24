---
name: docker-komodo-ops
description: Komodo Core stack deployment, container log diagnostics, MCPHub server management, and ARM64 Oracle VM operations. Use when diagnosing unhealthy containers, updating stacks, or managing MCP servers.
---

# Komodo & MCPHub Operations Guide

## 1. Komodo Stack Management

- **Key Stacks:**
  - `jarvis` (`6acbd534d1896f083b1d9a2f`): Runs `omniroute`, `jarvis-core`, `hermes`, `mcphub`, `playwright-mcp`.
  - `production-stack` (`6acbcce7d7f49d2e5b7fb6df`): Core production services (`shielddns`, etc.).
  - `vicoa` (`6acc37d9d1896f083b1da145`): Autonomous coding platform.
  - `media` (`6acc5f4188407764aa95c04c`): Jellyfin, Sonarr, Radarr, Prowlarr.
- **Deployment Workflow:**
  1. Commit and push changes to the target GitHub repo (default: `FaserF/smarthome-launcher`; private docs: `FaserF/wiki-docs`).
  2. Trigger or verify GHCR `linux/arm64` image build if application code changed.
  3. Execute `DeployStack` via Komodo MCP (`komodo`) and verify container health + logs.

## 2. MCPHub Self-Administration (`mcphub` MCP Server)

- Use `mcphub_list_servers` and `mcphub_get_server` to inspect connected MCP servers and tool counts.
- Use `mcphub_reload_server` or `mcphub_update_server` to hot-reload MCP integrations without restarting the stack.

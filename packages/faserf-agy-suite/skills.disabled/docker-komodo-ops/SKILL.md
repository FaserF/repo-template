---
name: docker-komodo-ops
description: Komodo Core stack deployment, container log diagnostics, MCPHub server management, and ARM64 host operations. Use when diagnosing unhealthy containers, updating stacks, or managing MCP servers.
---

# Komodo & MCPHub Operations Guide

## 1. Komodo Stack Management

- **Key Stacks:**
  - `core-ai` (`<stack-id>`): Runs `omniroute`, `agent-core`, `hermes`, `mcphub`, `playwright-mcp`.
  - `production-stack` (`<prod-stack-id>`): Core production services (DNS filter, etc.).
  - `coding-agent` (`<coding-stack-id>`): Autonomous coding platform.
  - `media` (`<media-stack-id>`): Jellyfin, Sonarr, Radarr, Prowlarr.
- **Deployment Workflow:**
  1. Commit and push changes to the target GitHub repo (e.g., `<app-repo>`; private docs: `<docs-repo>`).
  2. Trigger or verify GHCR `linux/arm64` image build if application code changed.
  3. Execute `DeployStack` via Komodo MCP (`komodo`) and verify container health + logs.

## 2. MCPHub Self-Administration (`mcphub` MCP Server)

- Use `mcphub_list_servers` and `mcphub_get_server` to inspect connected MCP servers and tool counts.
- Use `mcphub_reload_server` or `mcphub_update_server` to hot-reload MCP integrations without restarting the stack.

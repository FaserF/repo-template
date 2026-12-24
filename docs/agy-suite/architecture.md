---
title: "Architecture & Security"
description: "Design, hook lifecycle, ToS-safe prompt optimization, MCP App SEP-1865 protocol, and privacy guardrails for FaserF AGY Suite."
---

# Architecture & Security

## Why the Prompt Optimizer & Relay Are 100% ToS-Safe

- Runs **exclusively** through Antigravity's official, documented `hooks.json` (`PreInvocation`) lifecycle interface.
- **No binary patching**, **no TLS interception**, **no auth spoofing**, and **no API credential extraction**.
- Sends prompts only to **your own configured OmniRoute router** (`OMNIROUTE_URL`) with a short bounded timeout (`2.5s` default) and instant passthrough on error.
- Enforces `auto/*` and `smart/*` cascade targets so routing stays centrally controlled in OmniRoute.

## Cross-Platform Self-Routing Loop Prevention

`scripts/sync_platforms.py` prevents agents from delegating tasks to themselves:

- When exporting to `paseo`: excludes the `paseo` and `suite-settings` skills and prepends a platform guard to `AGENTS.md`.
- `hook_pre_invocation.py` checks `cfg["platform"]` and skips relay instructions if `relay_mode == platform`.

## MCP App Protocol (SEP-1865) & `@faserf/tokens` v10

- `scripts/mcp_server.py` implements stdio JSON-RPC 2.0 with zero external Python packages.
- `scripts/build-suite-ui.mjs` compiles `ui/settings.html` directly from `frontend-template/shared-tokens/{faserf-tokens,faserf-themes,faserf-base}.css` (with `--check` CI drift gate, zero external URLs, strict `default-src 'none'` CSP compatibility).
- `scripts/mcp-app-bridge.mjs` supports `ui/initialize`, live `applyDocumentTheme` & `applyHostStyleVariables`, `callServerTool`, `sendMessage` (including background `target: "new"`), `updateModelContext` context pills, `openLink`, `com.google.antigravity/toggle-aux-pane`, and `ResizeObserver`.
- `open_suite_settings` declares `aux_pane` (`hideFloatingComposer: true`) and `global` sidebar entrypoints.

## Hybrid `/fswarm` Orchestration & Safety

- `scripts/fswarm_orchestrator.py` automatically runs `hybrid_native_swarm` when local quota >= 15% and Emergency Relay is `off`, and switches to `zero_host_dag` below 15% quota or when Relay is active.
- Auto-wake of sleeping HA add-on / Dell worker enforces RAM (`>= 512 MB` HA, `>= 4096 MB` heavy) and CPU (`< 90%`) guards; personal GPU/workstation nodes remain behind `requires_approval`.
- Per-backend circuit breaking (2 consecutive transport failures) triggers immediate fallback across `remote_a2a -> paseo -> hermes -> omniroute -> local_flash`.

## Security & Public-Repo Privacy Guarantees

- All personal endpoints, OIDC issuers, client IDs, and bearer tokens live in private `config.json` / `auth.local.json` (`0600`).
- `auth_manager.py` and `suite_cli.py auth status` never print raw tokens.
- Direct SSH respects `require_approval` gates for personal GPU/workstation hosts.
- Automated tests verify zero private domains, Tailscale IPs, or secrets exist inside `packages/faserf-agy-suite/`.

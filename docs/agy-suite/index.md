---
title: "FaserF AGY Suite"
description: "Unified Antigravity SSoT plugin: Vector Memory, Fleet/A2A, Hybrid /fswarm, OmniRoute Prompt Optimizer & Emergency Relay, Paseo/OpenCode, MCPHub proxy, Direct SSH, HA OIDC SSO, 33 toggleable skills, @faserf/tokens v10 MCP App UI, and opt-out FaserF Themes."
---

<p align="center">
  <img src="../../packages/faserf-agy-suite/assets/logo.svg" width="96" height="96" alt="FaserF AGY Suite" />
</p>

# FaserF AGY Suite (`faserf-agy-suite`)

One modular, single-source-of-truth plugin replacing all legacy FaserF Antigravity plugins (`faserf-agy-memory`, `agy-fleet`, `faserf-agy-offload`, `faserf-agy-theme`) plus standalone local rules and skills.

## What Is Included

| Capability | Module | Default |
|---|---|---|
| **MCP App Settings UI** | 8-tab `ui://faserf-agy-suite/settings.html` built from `@faserf/tokens` v10 (`aux_pane` + `global`) | ON |
| **Unified Logging & Issue Reporter** | `log-spec.json` ring buffer (`250`), FE→BE bridge, opt-in GitHub issues (`gh` CLI / Device Flow / PAT, leak-guard, dedup, outbox) | Logging ON · Reporter OFF (opt-in) |
| **Hybrid `/fswarm`** | Native AGY `swarm` + OmniRoute, Paseo, Hermes & A2A (`<15%` auto DAG) | ON (opt-out) |
| **Universal `/swarm-review`** | Modular 7+2 pillar review, `efficiency-power`, CI/coverage, live HA/Jellyfin ops & final-reviewer gate | ON (opt-out) |
| **Auto Repo Scaffolding** | Opt-out `repo-template` scaffolding (`suite_cli.py scaffold`, `suite_scaffold_repo`) | ON (opt-out) |
| **Vector Memory (`pgvector`)** | Turn-0 recall, `PreToolUse` nudge, opt-in `Stop` sync | Query ON (opt-out), Sync OFF (opt-in) |
| **Fleet & A2A Orchestrator** | Node status, domain-aware routing, AgentCards, JSON-RPC 2.0 | ON (opt-out) |
| **OmniRoute & Paseo Offload** | `auto/fast`, `auto/coding`, `auto/smart`, Paseo, OpenCode, ACP | ON (opt-out) |
| **Dual-Mode Emergency Relay** | `/relay-omniroute`, `/relay-paseo`, `/relay-off` + zero-quota CLI | OFF (switch anytime) |
| **Lossless Prompt Optimizer** | ToS-safe `PreInvocation` hook (`auto/fast` → `auto/smart`) | OFF (configurable opt-out/in) |
| **MCPHub (`$smart`) Proxy** | Centralized gateway calls without hardcoded global tokens | Ready when configured |
| **Direct SSH MCP & Skill** | Unified `~/.ssh/config` + `config.json` discovery & exec | ON (approval gate on workstations) |
| **HA OIDC SSO (PKCE)** | Browser Web Auth + CLI/env fallback for Docker & headless | Ready when configured |
| **33 Toggleable Skills** | 18 recommended core ON (opt-out) · 15 specialized/design/RE OFF | Configurable per skill |
| **agy CLI `statusLine`** | Compact 1-line terminal bar (`suite_cli.py statusline`) | Opt-in snippet |
| **FaserF Dark / Light / OLED** | Theme presets, CLI themes & dynamic mascot SVG scripts | ON (opt-out) |
| **Cross-Platform Sync** | Export skills & rules to OpenCode, Paseo & Kilo Code | CLI (`sync-platforms`) |

## Architecture at a Glance

```mermaid
flowchart LR
  U["User Prompt"] --> H["PreInvocation Hook\n(Relay · Optimizer · Memory)"]
  H --> A["Antigravity / OpenCode /\nPaseo / Kilo"]
  A --> M["faserf-agy-suite-mcp\n(Settings UI · MCPHub · SSH · OmniRoute)"]
  M --> S["Live Backends\n(MCPHub · OmniRoute · Paseo · SSH · OIDC)"]
```

## Sub-Pages

- [Configuration, Settings UI & Auth](./configuration.md) — MCP App panel, `config.json`, HA OIDC SSO PKCE login, env vars & opt-out theme.
- [Examples & Workflows](./examples.md) — practical recipes for Relay, Prompt Optimizer, Fleet, SSH, Vector Memory & Sync.
- [Skills Catalog](./skills.md) — all 33 toggleable skills (recommended defaults vs opt-in).
- [Architecture & Security](./architecture.md) — ToS-safe hook lifecycle, privacy rules, and cross-platform loop guards.
- [Migration Guide](./migration.md) — replacing the 4 legacy plugins cleanly across desktop, Docker & remote nodes.

---
title: "FaserF AGY Suite"
description: "Unified Antigravity SSoT plugin v1.8: /autopilot & /quota-burn, Autonomous Headless Auto-Compact, Vector Memory, Fleet/A2A, Hybrid /fswarm, 7+2 Pillar /swarm-review & 3-Lens Audit, Ephemeral Workspace & Guardrail Hooks, Live Swarm Mission Control UI, OmniRoute Prompt Optimizer & Emergency Relay, Paseo/OpenCode, MCPHub proxy, Direct SSH, HA OIDC SSO, 41 toggleable skills, and opt-out FaserF Themes."
---

![FaserF AGY Suite](../assets/agy-suite-logo.svg)

One modular, single-source-of-truth plugin replacing all legacy FaserF Antigravity plugins (`faserf-agy-memory`, `agy-fleet`, `faserf-agy-offload`, `faserf-agy-theme`) plus standalone local rules and skills.

## What Is Included

| Capability | Module | Default |
|---|---|---|
| **Autonomous `/autopilot` & `/quota-burn`** | Multi-hour zero-question wave engine with `area:` deep-focus, Ultra last-% pacing, Infisical secrets, `pgvector` recall/learning, Scrum proposals, circuit breaker & PR auto-merge | ON (slash command) |
| **Autonomous Headless Auto-Compact** | Wait-idle-compact-and-resume helper (`autopilot_compact.py`) for `agy-headless` Docker nodes via `agy conversations compact --yes` | ON (opt-out) |
| **MCP App & Mission Control UI** | 8-tab `ui://faserf-agy-suite/settings.html` (`@faserf/tokens` v11) with Live Board, Members/Worktree Diffs & Interactive Graph Replay | ON |
| **Lifecycle Guardrail Hooks** | `SessionStart` context, `PreToolUse` command/reviewer guard, `PostToolUse` redacted audit, `PostInvocation` compaction watch, `Stop` diff/ADR gate | ON (configurable toggles) |
| **Workspace, Briefs & Worktrees** | Self-ignored `.faserf-swarm/` atomic plan state, SHA-256 brief freshness, local `backlog.json`, isolated git worktrees | Passive until used |
| **3-Lens Independent Reviewers** | `plan`, `blind` (diff-only), and `acceptance` (plan + checks + immutability) over Fleet + CLI + hybrid `/swarm` handoff | ON (opt-out) |
| **Opt-In 24h Update Check** | Bounded rate-limit-free HEAD redirect release check (`suite_cli.py update`) | OFF (opt-in) |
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
| **41 Toggleable Skills** | 23 recommended core ON (opt-out) · 18 specialized/design/RE/benchmark OFF | Configurable per skill |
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

- [`/autopilot` & `/quota-burn`](./autopilot.md) — multi-hour autonomous waves, feature-area deep-focus, Ultra last-% pacing, headless auto-compact & example prompts.
- [OSS Plugin & Tool Comparison](./oss-comparison.md) — build-vs-adopt matrix across `superpowers`, `ralph`, `continuous-claude`, `quotanap`, `security-guidance`, `pr-review-toolkit`, `serena`, `tokrim`, and `context7`.
- [Configuration, Settings UI & Auth](./configuration.md) — MCP App panel, `config.json`, HA OIDC SSO PKCE login, env vars & opt-out theme.
- [Examples & Workflows](./examples.md) — practical recipes for Relay, Prompt Optimizer, Fleet, SSH, Vector Memory & Sync.
- [Skills Catalog](./skills.md) — all 41 toggleable skills (recommended defaults vs opt-in).
- [Architecture & Security](./architecture.md) — ToS-safe hook lifecycle, privacy rules, and cross-platform loop guards.
- [Migration Guide](./migration.md) — replacing the 4 legacy plugins cleanly across desktop, Docker & remote nodes.

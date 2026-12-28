---
title: "OSS Plugin & Tool Comparison"
description: "Build-vs-adopt matrix mapping every integrated FaserF AGY Suite capability against established open-source GitHub plugins and libraries."
---

# OSS Plugin & Tool Comparison (Build vs. Adopt)

To avoid reinventing battle-tested tools, `faserf-agy-suite` keeps mature external plugins external, integrates lightweight MIT/Apache patterns directly with zero extra dependencies, and builds custom code only for fleet-specific orchestration (`agy-fleet`, `MCPHub`, `Cevlon Scrum`, `Ultra last-%`).

| Capability in `faserf-agy-suite` | Existing GitHub OSS Solution | Strategy | Rationale |
|---|---|---|---|
| **Planning, TDD, Debugging, Worktrees, Code Review** | [`obra/superpowers`](https://github.com/obra/superpowers) (MIT) | **Adopted externally** | Installed directly via `sync-config.sh`; duplicate suite skills (`tdd-bdd`, `bug-fix`, `verify`, `git-pr-workflow`, etc.) were pruned |
| **CLI Output Token Compaction** | [`devxdh/tokrim`](https://github.com/devxdh/tokrim) (`tkr`) | **Adopted externally** | Auto-hook installed by `sync-config.sh` with SHA-256 verification; cuts CLI noise 60–80% |
| **Semantic LSP Symbol Editing** | [`oraios/serena`](https://github.com/oraios/serena) | **Adopted externally** | External MCP/REPL server for AST/LSP cross-file lookups and refactors |
| **Live Library Docs Lookup** | Upstash [`context7`](https://github.com/upstash/context7) | **Adopted externally** | Accessed via MCPHub (`$smart`) — zero duplication |
| **Multi-Hour Autonomous Loop & Circuit Breaker** | [`frankbria/ralph-claude-code`](https://github.com/frankbria/ralph-claude-code) (MIT) | **Synthesized natively** | `autopilot_engine.py` + `autopilot_hooks.py` adapt dual-condition exit gates, retry cap & stagnation breaker with zero extra runtime deps |
| **Branch -> PR -> CI Fix -> Auto-Merge Loop** | [`AnandChowdhary/continuous-claude`](https://github.com/AnandChowdhary/continuous-claude) (MIT) | **Synthesized natively** | `autopilot_git_ci.py` integrates `gh` CI log fetch, PR review remediation, and gated squash auto-merge |
| **Quota Checkpoint & Resume** | [`oranmcclintock/quotanap`](https://github.com/oranmcclintock/quotanap) (MIT) | **Synthesized natively** | `.quotanap/handoff.json` schema-compatible checkpoints paired with `autopilot_quota.py` Ultra last-% pacing |
| **Static Security Guardrails (`eval`, `innerHTML`, `shell=True`)** | [`anthropics/claude-plugins-official`](https://github.com/anthropics/claude-plugins-official) (`security-guidance`) | **Pattern integrated** | Zero-dep `scan_security_guidance()` in `autopilot_discovery.py` + `PreToolUse`/`PostToolUse` hooks; avoids requiring Claude-only runtime |
| **Multi-Axis PR Review (`silent-failure`, comment drift)** | [`anthropics/claude-plugins-official`](https://github.com/anthropics/claude-plugins-official) (`pr-review-toolkit`) | **Pattern integrated** | Combined with `blind-edge-hunter`, `acceptance-auditor`, and `autopilot_sanity.py` acceptance criteria |
| **Hook Guardrails & 3-Lens Workflow** | [`magalz/ignis-swarm`](https://github.com/magalz/ignis-swarm) (MIT) | **Pattern integrated** | Python/ESM adaptation for Antigravity strict protojson hook contracts & Mission Control UI |
| **Declarative Rule Hooks (`hookify`)** | [`anthropics/claude-plugins-official`](https://github.com/anthropics/claude-plugins-official) (`hookify`) | **Not duplicated** | Covered by `command_rules.py` + `PreToolUse`/`Stop` hooks and lean `rules/AGENTS.md` |
| **Secrets Management (SSoT)** | [Infisical](https://github.com/Infisical/infisical) via MCPHub | **Adopted externally** | `autopilot_secrets.py` resolves keys strictly in memory via `infisical-list-secrets` |
| **Persistent Vector Memory** | PostgreSQL + [`pgvector`](https://github.com/pgvector/pgvector) | **Adopted externally** | `vector_client.py` + `autopilot_memory.py` reuse the existing `hermes_memory` DB |
| **Fleet Quota, A2A, Cevlon Scrum & Auto-Compact** | Custom (`ha-agy-headless`, `faserf-scrum-core`) | **Built in-house** | Tightly coupled to multi-node Antigravity Headless Docker (`7681`), Ultra 5h/weekly pacing, and Cevlon Hub SSE |

> All third-party licenses and attributions are tracked in [`packages/faserf-agy-suite/THIRD_PARTY_NOTICES.md`](https://github.com/FaserF/repo-template/blob/main/packages/faserf-agy-suite/THIRD_PARTY_NOTICES.md).

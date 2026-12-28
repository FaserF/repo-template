---
title: "Skills Catalog (41 Toggleable)"
description: "Complete list of recommended opt-out core skills and opt-in specialized, ops, design, MCP, testing, and reverse-engineering skills in FaserF AGY Suite."
---

# Skills Catalog

Every skill is individually toggleable via the MCP App Settings UI or `suite_cli.py skills enable|disable <name>` (moves cleanly between `skills/` and `skills.disabled/`).

## Recommended Core — ON by Default (Opt-Out)

| Skill | Purpose |
|---|---|
| `suite-settings` | Open MCP App UI or configure services, auth, relay, skills, theme |
| `vector-memory` | Hybrid `pgvector` search, pin durable lessons, sync status |
| `fleet` | Node health, RAM/battery headroom, A2A AgentCards |
| `delegate` | Domain-aware routing & A2A dispatch |
| `paseo` | Paseo & OpenCode async agent delegation |
| `a2a` | Direct A2A JSON-RPC 2.0 calls |
| `offload` | Master token-efficient routing hub |
| `omniroute` | OmniRoute `auto/fast` / `auto/coding` / `auto/smart` CLI |
| `relay` | Dual-Mode Emergency Relay & Prompt Optimizer |
| `fswarm` | Hybrid AGY `swarm` + Fleet DAG (auto `<15%` quota switch) |
| `autopilot` | Multi-hour zero-question autonomous engineering loop with `area:` deep-focus, Ultra last-% pacing, Infisical, `pgvector`, Scrum proposals & headless auto-compact |
| `quota-burn` | Alias for `/autopilot drain` — closes open topics cleanly down to `1.0%` floor with zero paid credit burn |
| `swarm-review` | Modular 7+3 pillar review, `efficiency-power`, CI/coverage, live-ops & 3-lens final-reviewer swarm |
| `audit-docs` | 1-file-per-decision ADRs/BDRs (`docs/{adr,bdr}/`) with `INDEX.md` enforced by the `Stop` hook |
| `project-setup` | Stack detection, lean project brief, SHA-256 freshness fingerprint & local `.faserf-swarm/backlog.json` |
| `simplify` | Quality-only post-change pass for reuse, control-flow clarity & `<= 500`-line file hygiene |
| `consolidate-memory` | Reflective cleanup of `vector-memory`, project brief freshness & local `.faserf-swarm/backlog.json` |
| `ssh-remote` | Unified direct SSH discovery & execution |
| `prompt-playbooks` | Centralized `/grill-me` engineering playbooks |
| `repo-template-preflight` | Pre-push validation, privacy & CI workflow audits |
| `quotanap` | Quota-aware checkpointing & autonomous resume |
| `python-quality` | Strict typing, Ruff formatting & architecture rules (`disable-slash-command: true`) |
| `security-and-guardrails` | Secrets, OWASP/LLM AppSec & infra guardrails (`disable-slash-command: true`) |

## Specialized, Ops & Third-Party — OFF by Default (Opt-In)

| Skill | Category |
|---|---|
| `ha-integration`, `ha-testing` | Home Assistant integration development & pytest |
| `athena-cognitive-governance` | Cognitive governance & GTO framing (incl. bundled `references/kernel/`) |
| `cloud-pool-ops`, `docker-komodo-ops` | Infrastructure operations |
| `gitnexus-code-intelligence`, `openwiki` | Graph-based code intelligence & living wikis |
| `playwright-e2e-verification` | Playwright MCP E2E & visual verification |
| `apple-design`, `design-taste-frontend`, `emil-design-eng`, `fix-layout-shift`, `frontend-design`, `impeccable` | Frontend design & UI polish skills (upstream licenses retained; no official Marketplace auto-update plugin) |
| `reverse-engineer-anything` | Reverse engineering & AgentEnv workflows (bundled because no official Marketplace plugin exists) |
| `benchmark` | Methodological performance audit (*"Explain the Number"*) for latency/throughput/memory claims |
| `mcp-builder` | FastMCP (Python) & MCP SDK (TS) server creation guide (from `ComposioHQ/awesome-claude-skills`) |
| `pict-test-designer` | Pairwise Independent Combinatorial Testing (PICT) test matrix designer (from `omkamal/pypict-claude-skill`) |

> **Companion Plugin (`obra/superpowers`):** Brainstorming, planning, TDD, systematic debugging, verification before completion, code review, and git worktrees are handled by [`obra/superpowers`](https://github.com/obra/superpowers). Duplicate skills (`tdd-bdd`, `bug-fix`, `verify`, `git-pr-workflow`, `suite-plan`, `investigate`, `deep-review`) were pruned alongside `jules-orchestration` and `animate`.

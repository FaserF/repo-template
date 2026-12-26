---
title: "Skills Catalog (44 Toggleable)"
description: "Complete list of recommended opt-out core skills and opt-in specialized, ops, design, and reverse-engineering skills in FaserF AGY Suite."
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
| `swarm-review` | Modular 7+3 pillar review, `efficiency-power`, CI/coverage, live-ops & 3-lens final-reviewer swarm |
| `deep-review` | Universal multi-surface deep code review, P0–P3 fix wave & live smoke verification |
| `suite-plan` | Adaptive Phase 0 planning (3 archetypes + Split Gate, frozen contracts, atomic `.faserf-swarm/active/` staging) |
| `tdd-bdd` | Outer-loop Given/When/Then BDD + inner-loop Red-Green TDD with boundary-only mocking |
| `bug-fix` | Repro-first regression playbook with root-cause trace & 2-failure `attack-the-premise` escalation |
| `investigate` | Read-only forensics & architecture analysis separating Observed, Inferred & Unknown facts |
| `audit-docs` | 1-file-per-decision ADRs/BDRs (`docs/{adr,bdr}/`) with `INDEX.md` enforced by the `Stop` hook |
| `project-setup` | Stack detection, lean project brief, SHA-256 freshness fingerprint & local `.faserf-swarm/backlog.json` |
| `verify` | Live runtime behavior observation (CLI, HTTP, Playwright, container health) before committing |
| `simplify` | Quality-only post-change pass for reuse, control-flow clarity & `<= 500`-line file hygiene |
| `consolidate-memory` | Reflective cleanup of `vector-memory`, project brief freshness & local `.faserf-swarm/backlog.json` |
| `ssh-remote` | Unified direct SSH discovery & execution |
| `prompt-playbooks` | Centralized `/grill-me` engineering playbooks |
| `repo-template-preflight` | Pre-push validation, privacy & CI workflow audits |
| `quotanap` | Quota-aware checkpointing & autonomous resume |
| `git-pr-workflow` | Standardized branch, conventional commit & PR flow (`disable-slash-command: true`) |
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

> **Removed:** `jules-orchestration` (replaced by A2A) and `animate` were intentionally excluded.

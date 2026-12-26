---
name: suite-plan
description: Adaptive Phase 0 planning with 3-archetype triage (Bootstrap, Build/Change, Investigate), Split Gate, early mode selection, YAGNI gate, frozen Wave 0 contracts, optional Plan Review, and atomic .faserf-swarm/active/ staging.
---

# `/suite-plan` — Adaptive Contract-Driven Phase 0 Planning

Use `/suite-plan` before non-trivial implementation work to prevent drift, over-engineering, and bloated context handoffs.

## 1. Silent 3-Archetype Triage & Split Gate

Classify the request silently before proposing a plan:
- **Bootstrap:** Greenfield project/module creation.
- **Build / Change** *(modifiers: `fix`, `refactor`, `epic`, `replan`)*: New feature, behavioral change, or multi-file refactor.
- **Investigate:** Read-only root-cause forensics or architectural audit (switch to `/investigate` if no edits are needed).
- **Split Gate:** If the request bundles > 1 independent deliverable or spans > 3 unrelated surfaces, stop and propose splitting into sequential slices first.

## 2. Early Execution Mode Selection

Select execution mode upfront:
- **`solo`**: Single-module change (`<= 3` files); skip Phase 0.5 staging on trivial fast path.
- **`/fswarm`** *(default for multi-module work)*: Hybrid native AGY + external Fleet (`OmniRoute`, `Paseo`, `Hermes`, `AGX`, `A2A`).
- **`/swarm`**: Native Antigravity multi-worker waves with isolated `workspace="share"` workers.
- **`/boost`** / **`/teamwork`**: High-rigor verification or multi-agent team when available.

## 3. YAGNI Gate & Frozen Wave 0 Contracts

1. Read `docs/adr/INDEX.md` and `docs/bdr/INDEX.md` (if present) first.
2. Apply **subtract-before-you-add** and **YAGNI**: cut speculative abstractions.
3. Freeze shared contracts (types, API routes, CLI flags, schemas) in Wave 0 before parallel coding waves.
4. Define observable **Given / When / Then** BDD acceptance criteria and flag any required `[ADR]` / `[BDR]` decisions.
5. Optional 1-pass pre-proposal review: call `suite_lens_review(lens="plan", plan_text=...)` (or `suite_cli.py lens-review plan`).

## 4. Phase 0.5 — Atomic Workspace Staging & Payload-Only Handoff

After plan approval, stage ephemeral workspace state atomically:
```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" workspace prepare \
  --slice-id <slug> --goal "<goal>" --archetype build --mode fswarm --plan-file <plan.md>
```
Or call MCP tool `suite_workspace_prepare(...)`.

- Tell the user in prose to run `/compact` and launch the chosen mode from the slash menu.
- Provide **payload-only** fenced blocks (`Preserve: .faserf-swarm/active/manifest.json, branch, base_sha, next wave...`) — NEVER put `/compact` or `/swarm` inside a copyable fenced block.
- On completion, close in strict order: (1) `@doc-auditor` ADRs/BDRs + `INDEX.md`, (2) `project mark-fresh` / brief refresh, (3) 3-lens `blind` + `acceptance` review, (4) `workspace archive --reason completed`.

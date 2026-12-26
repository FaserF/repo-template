---
name: investigate
description: Read-only architectural forensics and incident investigation separating Observed, Inferred, and Unknown facts (optionally parallelized via /fswarm).
---

# `/investigate` — Read-Only Forensics & Architecture Analysis

Use `/investigate` for incident triage, root-cause analysis, or deep architecture questions without editing code.

## Rules

1. **Strictly Read-Only:** Never edit repository files during investigation.
2. **Check Existing Memory & Indexes First:** Query `docs/adr/INDEX.md`, `docs/bdr/INDEX.md`, and `/vector-memory` before broad file reads.
3. **Parallelize Wide Scans:** For multi-module or multi-service forensics, fan out read-only sub-queries via `/fswarm` (`omniroute` / `agx` / `hermes`) to preserve host quota.
4. **Epistemic Discipline:** Separate every finding explicitly into three sections:
   - **Observed:** Direct command outputs, log lines, stack traces, and `file:line` citations.
   - **Inferred:** Hypotheses logically derived from observed evidence (clearly labeled with confidence).
   - **Unknown:** Missing telemetry, untestable branches, or environment gaps requiring user or live confirmation.

---
name: simplify
description: Quality-only post-change pass over modified files to remove duplication, simplify control flow, prune dead code, and enforce <= 500-line file hygiene without changing intended behavior.
---

# Post-Change Code Simplification (`/simplify`)

Improve maintainability, clarity, and reuse across recently changed code **without hunting for functional bugs** (use `/swarm-review` or `blind-edge-hunter` for bug/security audits).

## Scope

Inspect `git diff HEAD` (plus newly added files) across 4 focused dimensions:

1. **Reuse & Deduplication:**
   - Replace copy-pasted logic with shared helpers already present in the repo or a small cohesive utility.
2. **Control-Flow Clarity:**
   - Flatten nested conditionals with early returns, remove dead branches, redundant conversions, and unused imports/variables.
3. **File & Function Hygiene:**
   - Enforce `<= 500` lines per file (target `< 250` lines); split cohesive sub-modules rather than packing helpers into one giant file.
   - Keep exception handling strict (`raise ... from e` or bare `raise`, never silent `except: pass`).
4. **Zero-Regression Guard:**
   - Never alter public API contracts, test assertions, or intentional edge-case guards.
   - Re-run affected linters (`ruff check`, `eslint`) and unit tests immediately after simplifying.

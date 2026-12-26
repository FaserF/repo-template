---
name: audit-docs
description: Maintain 1-file-per-decision ADRs (docs/adr/ADR-NNN-*.md) and BDRs (docs/bdr/BDR-NNN-*.md) with lean INDEX.md tables enforced by the Stop hook.
---

# `/audit-docs` — Auditable ADR & BDR Decision Trails

Record architectural and business **why** in auditable files instead of narrative inline comments.

## Layout & Rules

- **Technical decisions:** `docs/adr/ADR-NNN-kebab-slug.md` + row in `docs/adr/INDEX.md`
- **Business rules:** `docs/bdr/BDR-NNN-kebab-slug.md` + row in `docs/bdr/INDEX.md`
- **One file per decision:** Never combine multiple decisions into one file. Read `INDEX.md` first to select the next sequential `NNN`.
- **Stop Hook Enforcement:** Any `ADR-NNN*.md` or `BDR-NNN*.md` file missing from its `INDEX.md` blocks session completion until indexed.

## Minimal Template

```markdown
# ADR-NNN: <Concise Decision Title>

- **Status:** Accepted | Superseded by ADR-XXX
- **Date:** YYYY-MM-DD

## Context
<Problem, constraints, and alternatives considered.>

## Decision
<Exact choice made.>

## Consequences & Proof
- <Trade-offs and exact test/module path proving the invariant.>
```

## `INDEX.md` Row Format

```markdown
| ID | Title | Status | File |
| :--- | :--- | :--- | :--- |
| ADR-001 | Concise title | Accepted | [ADR-001-slug.md](ADR-001-slug.md) |
```

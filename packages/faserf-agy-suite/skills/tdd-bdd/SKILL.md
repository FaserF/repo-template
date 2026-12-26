---
name: tdd-bdd
description: Outer-loop BDD (Given/When/Then) + inner-loop Red-Green-Refactor TDD with boundary-only mocking and anti-Goodhart test integrity.
---

# `/tdd-bdd` — Outer-Loop BDD + Inner-Loop TDD

Enforce real behavioral verification on every code change.

## Loop

1. **Outer Loop (BDD):** State observable `Given / When / Then` acceptance criteria at the public boundary (CLI, HTTP/MCP handler, UI state, public module API).
2. **Red First:** Write a failing behavioral test proving the bug or missing requirement. Run the test and observe the failure before editing production code.
3. **Green (Minimal):** Implement the smallest clean change that makes the test pass (YAGNI, `<= 500` lines/file, no `raise e`, no silent `except: pass`).
4. **Refactor:** Remove duplication while keeping tests green.

## Anti-Goodhart & Boundary-Only Mocking Rules

- Mock ONLY external boundaries (network, clock, external process, hardware). Never mock the internal unit under test.
- Never weaken existing assertions or commit `.only`, `.skip`, `#[ignore]`, `t.Skip`, `@ts-ignore`, `eslint-disable`, or bare `// nolint` (enforced by the `Stop` hook).
- Avoid narrative inline comments explaining *what* the code does; record *why* in `docs/adr/` or `docs/bdr/`.
- Report observed commands, exit codes, and real coverage percentage factually.

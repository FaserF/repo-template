---
name: verify
description: Verify runtime behavior end-to-end by building, running, and observing live outputs (CLI, HTTP, Playwright, container health) rather than relying only on unit tests or typechecks.
---

# Live Runtime Verification (`/verify`)

**Verification means runtime observation.** Unit tests and linters check isolated contracts; this skill exercises the real changed surface and captures observable evidence before committing nontrivial runtime changes.

Skip this skill if a diff only touches docs, comments, or test-only files with no executable runtime path.

## Workflow

1. **Identify affected runtime surfaces** from `git diff --name-only`:
   - CLI / scripts -> execute the actual command with realistic inputs and verify stdout, stderr, exit code, and side effects.
   - HTTP API / backend -> start or target the running service, issue real requests (`curl` / Python client), verify status codes, response schema, and auth behavior.
   - Web UI / MCP App -> render in headless browser / Playwright or Node JS parser, check console errors, interactive handlers, and responsive layout.
   - Hooks / plugins -> pipe real JSON payloads on `stdin`, verify strict `stdout` schema and wall-clock latency.
2. **Capture concrete evidence:**
   - Record exact command, exit code, measured latency, and relevant output snippet (redacting any secrets).
   - Confirm failure paths / edge cases fail cleanly without unhandled tracebacks.
3. **Clean up ephemeral state:**
   - Remove temporary test directories/containers/worktrees before finishing so `git status` contains only intended edits.
4. **Report concisely:**
   - `PASS` / `FAIL` per surface with exact command and observed result. Never claim verification without running the surface.

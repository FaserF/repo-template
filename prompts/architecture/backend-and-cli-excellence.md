---
id: architecture/backend-and-cli-excellence
title: Backend, Resilient API & CLI-First Excellence
category: architecture
summary: Optimize backend services for async I/O, query performance, shared/api_client resilience, strict typing, and headless CLI debuggability.
recommended_for: [python, go, node, ha-integration, ha-addon]
replaces:
  - roles/backend_profi.md
  - tasks/cli_first_ai_auto_debug.md
---

# Playbook: Backend, Resilient API & CLI-First Excellence

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect entrypoints, DB/API layers, and CLI flags before asking.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target, Ownership & Optimization Focus:**
  1. **Target Repository:** Which `@FaserF` repository or service path are we optimizing?
  2. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for shared `repo-template` SDK work + agreed target delivery) or contributor PR mode?
  3. **Primary Objective:** Async/DB performance tuning, external API resilience (`ETag`/rate-limit/circuit-breaker), CLI-first headless decoupling, or security/auth hardening?
- **Round 2 — Technical Trade-Offs:**
  1. **CLI / Headless Contract:** Should core operations expose structured `--json` CLI commands (`--dry-run`, `--check`) decoupled from GUI/web runtime dependencies?
  2. **Caching & Persistence:** Confirm SQLite `ETag`/`Last-Modified` cache, PostgreSQL async indexing, or in-memory TTL bounds.

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Reuse `shared/api_client/`, `faserf-ha-templates`, `faserf-addon-sdk`, `faserf-update-core`, `faserf-ai-core`, and `go/updatecheck` instead of writing custom retry loops, logging redactors, or GitHub release pollers.
- **Upstream Missing Features:** If you need a new shared backoff policy, auth middleware, logging filter, or CLI helper useful across repos, add it to **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or submit a PR for everyone else** — then consume it downstream.
- **Tooling Routing:** Use **local `gh` CLI** (`gh pr`, `gh issue`, `gh run`, `gh api` fallback only when no subcommand exists) locally, and **MCPHub MCP** (`$MCPHUB_URL`) for external tool/service inspection.

## 3. Execution Blueprint & Dec 2026 (`v10`) Standards

1. **Clean Modular Services & CLI-First Decoupling:**
   - Decouple business logic from HTTP/GUI handlers so every critical workflow can run headlessly via CLI with deterministic exit codes and machine-readable `--json` diagnostics for AI self-healing.
   - Keep every module `<= 500` lines (target `< 250` lines) using guard clauses and single-responsibility services.
2. **Async I/O, Database & External API Resilience:**
   - Use async I/O (`aiohttp`, async SQLAlchemy/asyncpg) across backend paths; eliminate blocking calls on the event loop and resolve N+1 queries with explicit joins/indexes.
   - Enforce `User-Agent`, conditional `ETag` / `If-Modified-Since` (`HTTP 304` zero-cost), `Retry-After` / `X-RateLimit-*` pacing, and ban-protection circuit breakers on all external REST calls.
3. **Security, Typing & Exception Hygiene:**
   - Require strict auth validation on all `/api/*` endpoints (except health/auth probes), parameterized queries, and secret redaction via unified `@faserf` loggers.
   - Enforce 100% strict typing (`mypy` / `pyright` / Go types), explicit `encoding="utf-8"`, and `raise ... from err` (never `raise e` or `except: pass`).

## 4. Verification Checklist

- [ ] Targeted unit & integration tests run fast on `dell-worker` (or local shell) and cover failure/timeout/rate-limit paths.
- [ ] Headless CLI flags (`--help`, `--check` / `--dry-run`, `--json`) execute cleanly without GUI dependencies.
- [ ] `ruff check`, `mypy`/`pyright`, or `golangci-lint` pass with zero warnings; all files `<= 500` lines.

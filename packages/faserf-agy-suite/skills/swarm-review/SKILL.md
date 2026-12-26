---
name: swarm-review
description: Universal modular 7+2 pillar project review, efficiency/power, CI/coverage, live HA/Jellyfin ops, fix & final-reviewer swarm.
---

# `/swarm-review` — Official-Pattern 7+2 Pillar Audit, Fix & Verification Swarm

Run `/swarm-review` to analyze, plan, fix, harden CI/test coverage, verify, and independently gate **any** repository using `faserf-agy-suite`'s hybrid `/fswarm` + official Antigravity `swarm` architecture (`swarm_pane`, `monitor`, 7+2 stack-aware specialists, `verifier`, `final-reviewer`).

## Quick Invocation

- **Chat:** `/swarm-review` (optional: target path, pillars, `--audit-only`, `--confirm-plan`)
- **CLI:**

  ```bash
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" review plan [repo_path] --pillars all --mode autopilot
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" review run [repo_path] --pillars all --mode audit-only --format markdown
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" review pane --conv-id <conv-id> --repo [repo_path]
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" review fleet plan --manifest fleet.yml --repos-root .. --archetype ha-integration --wave-size 5 --init-ledger ledger.json
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" review fleet status --ledger ledger.json --format markdown
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" mcphub call <tool_name> '{}'
  ```

- **Hybrid-First & 5-Backend Routing (v1.5):** Combines **AGX**, **AGY** (native `/swarm` & remote A2A), **OmniRoute**, **Paseo**, and **Hermes** based on pillar domain and quota. In `hybrid_native_swarm`, read-only audits (`docs-readme`, `ci-tests-coverage`, `security-guard`, `feature-parity`) offload automatically to `/fswarm`, while deep code/UI/live-ops work and `final-reviewer` run on native `/swarm`. In `zero_host_dag` mode, ALL pillars run 100% externally with grounded inline repository context bundles (`swarm_review_context.py`) — balanced monorepo round-robin scanning (2,500-file cap), Compose UI & motion detection, uncommitted `git status` awareness, and defensive static-review framing with `quality_guard` refusal/no-FS rejection.

- **Official Swarm UI & Features (v1.5.0):**
  - Open the live Overview/Board anytime with **`/swarm board`** (default shortcut **`alt+s`**).
  - Auto-generate `<appData>/brain/<conv-id>/.system_generated/swarm/plan.json` via `suite_cli.py review pane` or MCP `suite_swarm_pane_write` (toggles: `write_swarm_pane`, `screenshot_timeline`, `allow_fork_workers`, `model_hotswap_on_quota`).
  - Use `swarm(action="model", ...)` to hot-swap a worker on quota/capacity exhaustion instead of `kill` + `add`.
  - Pass `tasks` (sharded fan-out), `n` (homogeneous copies), or `fork="coordinator"` when supported by the phase spec.
  - UI workers log `Screenshot: <absolute path> | <summary <=10 words>` for the Swarm UI Screenshot Timeline.

- **MCP:** `suite_swarm_review_plan`, `suite_swarm_review_run`, `suite_swarm_pane_write`
- **GitHub Bot:** `@faserf-hermes-agent swarm-review [audit|autofix] [pillars]` or `/swarm-review` (dispatches `reusable-swarm-review.yml`)

## 7 Core Pillars + 2 Modular Live-Ops Specialists

Auto-selected by repository archetype (`modules.swarm_review.auto_select_by_archetype: true`), skipping irrelevant pillars (e.g., SPA `ui-ux-motion` on headless/HA-config repos):

1. **`ui-ux-motion`** — WCAG 2.2 AA contrast & focus rings, `@faserf/tokens@11` (`oklch()`) / Compose TV D-pad focus, animations/transitions, `prefers-reduced-motion`, layout-shift stability, Vite/TS builds, and headless/Playwright checks where UI exists.
2. **`security-guard`** — Secrets/privacy/PII leak scan, OWASP 2025/2026 & LLM AppSec, auth/RBAC/OIDC/WebSocket safety, redaction (`ISSUE_KEYS_TO_REDACT`), least-privilege CI permissions, SHA-pinned Actions.
3. **`docs-readme`** — README accuracy, broken relative links, `docs/` & `AGENTS.md` sync, HA Marketplace exclude markers (`<!-- ha-marketplace:exclude-start/end -->`), stale version/CLI/skill/plugin counts (`plugins/repository.json`), Astro slug collisions, hardcoded `/root/` paths in scripts/tests.
4. **`feature-parity`** — `TODO`/`FIXME`/`TBD`/`NotImplementedError` (outside ABCs/tests), gateway/route & `web/src` `/api/v1/*` parity, `*_ENABLED` feature-flag parity (`config.py`/`entrypoint.py`), UI stub labels (`"Log Round"`/`"Step Bot Turn"`) & `Math.sin` fake engines.
5. **`bugs-logic-flow`** — Logic/state/race/timeout/retry bugs, exception hygiene (no `raise e`, no silent `except: pass`), HA 2026.12+ `UpdateFailedUnreachable` vs. `UpdateFailed`, UTF-8 I/O, `<= 500`-line limit, no test deps in runtime dependencies.
6. **`ci-tests-coverage`** — Dec 2026 CI invariants (`checkout@v7`, `setup-python@v7`, `setup-node@v7`, `github-script@v9`, SHA-pinning, `timeout-minutes` on non-caller jobs, `cancel-in-progress`), coverage measurement (`pytest --cov` / `vitest --coverage` / `dotnet test`), Playwright E2E readiness for `web/`/`demo-site/`, and missing unit/regression tests.
7. **`efficiency-power`** — CPU/RAM/I/O efficiency, polling intervals, HTTP ETag/caching, debouncing/batching, bundle sizes, Android battery/wake-lock/Doze, HA recorder/standby/energy optimization, token efficiency.
8. **`ha-live-ops`** *(auto for `ha-config`)* — Backup-First via configured `backup_tool`, live inspection via SSH/MCPHub (system, logs, repairs, add-ons, automations, notifications, dashboards, power savings), safe YAML fixes + `ha core check`.
9. **`ha-integration-live-ops`** *(auto for `ha-integration`)* — Correlate read-only HA Prod logs/repairs with code; audit HACS/`manifest.json` (`quality_scale`, `iot_class`, `integration_type`), EN+DE translation parity & clear `data_description` tooltips, HA 2026.12+ `UpdateFailedUnreachable`/`runtime_data`/`async_step_reconfigure`/`diagnostics.py` redaction, blocking event-loop I/O, and batched HA Dev deploy/reload/log smoke verification (`live_adapters.ha_dev`).
10. **`jellyfin-live-ops`** *(auto for `jellyfin-plugin`)* — Live Jellyfin/Seerr diagnostics (ABI, plugins, libraries, sessions, logs), async `.Result`/`.Wait()` safety, `.NET` build/test, optional DLL deploy + server restart + post-restart log verification.

> **Commit Rule:** Commit atomically as `faserf-hermes-agent[bot]` after **every completed subtask** before starting the next pillar or repo.

## Execution Protocol (Official Swarm Mode Pattern)

### Phase 0 — Auto-Detection & Fast Pre-Scan

Run `suite_swarm_review_plan` (or `suite_cli.py review plan <repo>`). It auto-detects `repo_profile`, runs the zero-token static pre-scanner (`signals`), selects `hybrid_native_swarm` vs. `zero_host_dag` (automatic below 15% quota or when Emergency Relay is active), and outputs `swarm_pane_plan`.

### Bootstrap Official Swarm (`hybrid_native_swarm`)

1. Load builtin **`swarm_pane`** skill.
2. Call `swarm(action="title", title="Swarm Review: <repo>")`.
3. Write `<appData>/brain/<conv-id>/.system_generated/swarm/plan.json` using `swarm_pane_plan`.
4. Spawn `monitor` (`model="flash_lite"`): brief it to load builtin **`swarm_monitor`**, schedule its 3-minute daemon stall-check cron, and go dormant on `[done]`.

### Phase 1 — Parallel Specialist Audits

- Dispatch read-only pillar audits via hybrid `/fswarm` (`suite_swarm_review_run`) where healthy, **and/or** spawn native `swarm` workers (`workspace="inherit"`) for all selected pillars (automatic fallback whenever external backends return `needs_local_fallback: true` or fail).
- In `zero_host_dag` mode, skip native `swarm` and execute 100% via `suite_swarm_review_run`.

### Phase 2 — Consolidated P0–P3 Fix Plan

- Deduplicate findings across all selected pillars, rank `P0` (critical/security/breakage) → `P3` (polish).
- Assign **strictly disjoint file ownership** to each Phase 3 fixer.
- Stop here only if `--audit-only` or `--confirm-plan` was requested.

### Phase 3 — Parallel Fixes (`workspace="share"`)

- Spawn focused fixer workers with `workspace="share"` (isolated working copy per worker).
- Require targeted unit/regression tests for every behavior change.
- For visible UI changes, workers save screenshots under their own `<appData>/brain/<conv-id>/` and post:
  `Screenshot: <absolute path> | <what changed, <=10 words>`
- Merge every worker's edits cleanly into the coordinator working tree **before** killing workers.

### Phase 4 — `verifier`

- Spawn `verifier` (`workspace="inherit"`) to run the full `verify_commands` suite (lint, typecheck, builds, unit tests, coverage, headless/Playwright UI checks).

### Phase 5 — Independent `final-reviewer` Gate

- Spawn an independent `final-reviewer` (must **never** have edited Phase 3 files) to inspect the full `git diff` against all selected pillars, Dec 2026 standards, coverage delta, and public-repo privacy rules.
- Coordinator posts `[done]` and cleans up workers only after `final-reviewer` posts `APPROVE`.

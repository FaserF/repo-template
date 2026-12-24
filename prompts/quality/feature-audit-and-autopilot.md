---
id: quality/feature-audit-and-autopilot
title: Full-Stack Feature Audit & Milestone Autopilot
category: quality
summary: Audit UI-to-Backend-to-Test parity gaps and execute scoped, verified full-stack delivery milestones without blind runaway loops.
recommended_for: [all, python, node, go, android-app, ha-integration, ha-addon, web]
replaces:
  - tasks/check_all_features.md
  - tasks/ai_own_add_new_features.md
  - tasks/eat-sleap-code-repeat.md
---

# Playbook: Full-Stack Feature Audit & Milestone Autopilot

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — replace legacy blind timers with agreed, high-leverage milestones.**
> Inspect `project_manifest.json` (if present), routes/services, UI views, and tests before asking questions via `ask_question` (with `(Recommended)` defaults).

- **Round 1 — Target, Ownership & Execution Mode:**
  1. **Target Repository:** Which `@FaserF` repository or local checkout are we auditing/expanding?
  2. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for upstream `repo-template` additions + agreed target delivery) or contributor PR mode?
  3. **Engagement Mode:**
     - `(Recommended) Parity Gap Audit + Fix` (close dead UI controls, unexposed backend endpoints, and missing tests)
     - `Scoped Feature Autopilot` (stabilize bugs first, then ship 1–3 prioritized full-stack enhancements end-to-end)
- **Round 2 — Prioritized Milestone Selection:**
  1. Present the top 3 concrete gaps or high-value enhancements discovered in the codebase and let the user pick which milestone(s) to ship in this run.
  2. Confirm whether any shared capability belongs upstream in `FaserF/repo-template` first.

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Any cross-cutting feature discovered or added (shared UI widgets, logging, update engines, notification payloads, API caching, CI gates) MUST be modeled centrally in **`FaserF/repo-template`** rather than duplicated locally.
- **Upstream Missing Features:** Implement missing reusable building blocks in **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open an upstream PR for everyone else** — then integrate them into the target repository.
- **Tooling Routing:** Use **local `gh` CLI** (`gh issue`, `gh pr`, `gh run` with `--json`/`--jq`) for backlog/CI triage, and **MCPHub MCP** (`$MCPHUB_URL`) for external runtime checks (HA, ADB, Playwright, docs).

## 3. Execution Blueprint & Dec 2026 (`v10`) Standards

1. **Phase 1 — Stabilization & Full-Stack Gap Matrix:**
   - Trace **UI → API/Handler → Service → Storage → Tests**: flag dead UI buttons/toggles, orphaned backend endpoints/options lacking UI/CLI exposure, and untested error branches.
   - Fix existing broken tests, type errors, or lint failures before adding new surface area.
2. **Phase 2 — End-to-End Milestone Implementation:**
   - Deliver each approved feature across **all** layers (data model/config, async service, REST/WS/CLI/HA entity, `@faserf/*` v10 UI, i18n EN/DE where applicable, and automated tests).
   - Respect `<= 500` lines per file, strict typing, unified redacted logging, and `raise ... from err` exception hygiene.
3. **Phase 3 — Self-Healing Verification Loop:**
   - Run targeted tests on `dell-worker` (or local shell), fix regressions iteratively until linters, typechecks, and unit/E2E suites are 100% green.

## 4. Verification Checklist

- [ ] Zero dead UI controls or unvalidated backend routes in touched modules.
- [ ] New unit/integration/Playwright tests cover every closed gap and newly added feature.
- [ ] All files `<= 500` lines, linters/typecheckers pass, and privacy checks pass with zero findings.

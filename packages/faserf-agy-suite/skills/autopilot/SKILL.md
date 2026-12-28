---
name: autopilot
description: Multi-hour zero-question autonomous repo engineering loop (default 2h, min 1h adaptive) using Ultra last-% quota pacing, /fswarm, /swarm-review, Cevlon Scrum Board, Infisical, pgvector, and auto-compact.
---

# `/autopilot` — Multi-Hour Autonomous Engineering Engine

Invoke `/autopilot [duration | focus | flags]` to analyze, plan, fix, optimize, test, document, commit, push, safely dev-deploy, remediate CI/PR failures, and propose complex epics **with zero user questions**.

## Examples

- `/autopilot` — Full-throttle across all 6 domains (`>= 1h` min, `2h` default, adaptive while ROI-positive work exists).
- `/autopilot 4h security ui` — Focus 4 hours on security and UI/UX.
- `/autopilot 3h area:scrum module:web/src/components/media` — Deep-focus modernization (auto-merge on green) + feature expansion (PR left open / complex epic proposal) for specific modules.
- `/autopilot drain` (or `/quota-burn`) — Close open topics cleanly inside remaining Ultra `%` down to `1.0%` floor.
- `/autopilot status` | `/autopilot stop` | `/autopilot resume`
- Flags: `--no-deploy`, `--deploy-prod`, `--dry-run`, `--no-push`, `--no-merge`, `--no-telegram`.

## Autonomous Wave Loop (ZERO `ask_question`)

1. **Start:** Hook or `suite_cli.py autopilot start "<args>"` bootstraps missing secrets via MCPHub Infisical (`Jarvis-Fleet`/`prod`, in-memory only), queries live `agy-fleet` Ultra quota + `unified_quota.py`, recalls `pgvector` `[pinned]` guardrails, and writes `.faserf-swarm/autopilot/session.json` + `.quotanap/handoff.json`.
2. **Quota Bands (0 paid overage credits):**
   - `full_throttle` (`> 20%`): max 8 files/wave, `hybrid_native_swarm`.
   - `focused_waves` (`6–20%`): max 4 files/wave, 75%+ `/fswarm` offload.
   - `topic_closing` (`1.0–6%`): finish in-flight items or 1–2 file fixes, 90%+ external offload.
   - `zero_host_or_rotate` (`<= 1.0%`): stop cleanly in `drain` mode; rotate fleet account or switch to `zero_host_dag` in `full` mode.
3. **6 Priority Domains:** `security` -> `bugs` -> `ui-ux` -> `incomplete-todos` -> `optimizations` -> `new-features` (P0 CI failures & PR review comments always come first).
4. **Sanity Gate (`>= 0.70`):** Cheap critic (`OmniRoute auto/smart` -> `AGX` -> heuristic) rejects speculative rewrites, cosmetic churn, and breaking API changes.
5. **Delivery Policy:**
   - Small / small-medium non-feature (`<= 6` files): direct atomic commit to `main` (`faserf-hermes-agent[bot]`, `[PREFIX-N]`) + push.
   - Medium / large non-feature: branch `autopilot/<key>-<slug>` + PR -> fix CI/reviews -> squash auto-merge when CI + 3-lens blind + safe dev deploy are green.
   - Small/medium `new-features`: branch + tests + PR left open (`in_review`) for human merge.
   - `complex_epic` `new-features`: plan only -> Cevlon Scrum Board (`kind="proposal"`, `status="planned"`, `design_spec_md`, `sanity_score`) + Telegram card.
6. **Circuit Breaker & Auto-Compact:** Max 2 retries per wave before Protocol-413-safe rollback of wave files; stagnation stops after 3 zero-progress waves. On `agy-headless` Docker, `autopilot_compact.py` waits until idle, runs `agy conversations compact --yes <id>`, and resumes cleanly.
7. **Complete Wave:** Call `suite_cli.py autopilot complete-wave` (or MCP `suite_autopilot_complete_wave`) to deploy, merge/propose, upsert `pgvector` `agy_lesson`, and checkpoint.

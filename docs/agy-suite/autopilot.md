---
title: "/autopilot & /quota-burn"
description: "Multi-hour zero-question autonomous engineering engine with feature-area deep-focus, Ultra last-% quota pacing, MCPHub Infisical secrets, PostgreSQL pgvector memory, Scrum proposals, and autonomous headless idle-compact."
---

# `/autopilot` & `/quota-burn`

`/autopilot` is a real slash command in **FaserF AGY Suite v1.8.0** that runs a repository through continuous, bounded, zero-question engineering waves (default **2h**, minimum **1h** adaptive). `/quota-burn` aliases `/autopilot drain` to cleanly close open topics inside your remaining Ultra subscription percentage down to `1.0%` without burning paid overage credits.

## Syntax & Flags

```text
/autopilot [duration] [domains...] [area:<path|module>...] [flags...] [instructions]
/quota-burn [domains...] [area:<path|module>...] [flags...] [instructions]
/autopilot status | stop | resume
```

| Option | Example | Effect |
|---|---|---|
| Duration | `90m`, `2h`, `4h`, `3.5h` | Sets target runtime; bare `/autopilot` runs `>= 1h` (default `2h`, extends while ROI-positive work exists) |
| Domains | `security`, `bugs`, `ui-ux`, `incomplete-todos`, `optimizations`, `new-features` (EN/DE aliases accepted) | Restricts candidate discovery (P0 CI failures & PR reviews always run first) |
| **Feature-Area Deep-Focus** | `area:scrum`, `module:web/src/components/media`, `focus:auth`, `bereich:api` | Restricts scanning & ranking to the targeted area, adds `focus:modernize` (auto-mergeable on green) and `focus:feature` (PR kept open / complex epic proposal) |
| Flags | `--no-deploy`, `--deploy-prod`, `--dry-run`, `--no-push`, `--no-merge`, `--no-telegram` | Overrides deploy, push, auto-merge, or Telegram summary settings |

## Ultra Last-% Quota Pacing (0 Paid Credit Burn)

Queries both local `unified_quota.py` and MCPHub `agy-fleet-agy_fleet_quota_summary`:

| Band | Remaining % | Max Files / Wave | Offload Target | Action |
|---|---|---|---|---|
| `full_throttle` | `> 20%` | 8 | 55% `/fswarm` | Full `hybrid_native_swarm` |
| `focused_waves` | `6% – 20%` | 4 | 75% `/fswarm` | Focused hybrid waves |
| `topic_closing` | `1.0% – 6%` | 2 | 90% `/fswarm` | Finish in-flight items or 1–2 file fixes |
| `zero_host_or_rotate` | `<= 1.0%` | 0 (`drain`) / 2 (`full`) | 100% external | Stop cleanly (`drain`) or rotate fleet account / `zero_host_dag` (`full`) |

## 6 Priority Domains, Sanity Gate & Delivery Policy

1. **Priority order:** `security` -> `bugs` -> `ui-ux` -> `incomplete-todos` -> `optimizations` -> `new-features` (plus P0 GitHub Actions failures and PR review requests first).
2. **Sanity & ROI Gate (`>= 0.70`):** Cheap critic (`OmniRoute auto/smart` -> `AGX` -> deterministic fallback) rejects speculative rewrites, cosmetic churn, and breaking API changes. Static `security-guidance` checks flag `eval(`, `exec(`, `shell=True`, `pickle.loads`, unsafe `yaml.load(`, and `innerHTML`/`dangerouslySetInnerHTML`.
3. **Git / PR / Scrum policy:**
   - Small / small-medium non-feature (`<= 6` files): direct atomic commit on `main` as `faserf-hermes-agent[bot]` with `[PREFIX-N]` Scrum reference + push.
   - Medium / large non-feature & **focused-area modernizations/refactors**: branch + PR -> fix CI/reviews -> **squash auto-merge** when `gh pr view --json statusCheckRollup` reports non-empty green checks + 3-lens blind + safe dev deploy are green.
   - Small / medium `new-features`: branch + tests + open PR left in `in_review` for human merge.
   - `complex_epic` `new-features`: **plan only** -> Cevlon Scrum Board card (`kind="proposal"`, `status="planned"`, `complexity_tier`, `sanity_score`, `design_spec_md`) + Telegram summary card.

## Secrets, Vector Memory & Circuit Breaker

- **Secrets via MCPHub Infisical:** `autopilot_secrets.py` resolves missing runtime keys (`CEVLON_SCRUM_TOKEN`, `SCRUM_WEBHOOK_TOKEN`, `HUB_API_TOKEN`, `OMNIROUTE_API_KEY`, `AEGISBOT_CONNECTOR_TOKEN`, `AGY_VECTOR_PG_PASSWORD`, `AGY_API_TOKEN`) strictly **in memory** from `Jarvis-Fleet` / `prod` — never printed or written to disk.
- **PostgreSQL `pgvector`:** `autopilot_memory.py` recalls `[pinned]` guardrails before each wave, deduplicates candidate churn, and upserts distilled `agy_lesson` chunks (`[pinned]` or `[expires_at:YYYY-MM-DD]`).
- **Circuit Breaker:** Max 2 retries per wave before Protocol-413-safe rollback of only the wave's explicit files; stops cleanly after 3 consecutive zero-progress waves.

## Autonomous Headless `/compact` (`agy-headless` Docker)

Mid-turn compaction is rejected by `antigravity-headless` (`409 busy_active_turn`). When `modules.guardrails.auto_compact_headless` is `true`, `hook_compaction_watch.py` and `autopilot_hooks.py` schedule **`scripts/autopilot_compact.py`** (single-instance `fcntl` lock):

1. Saves the prepared `Preserve: ...` block under `compact-watch/<conv_id>.preserve.txt` (`0o600` when supported) and writes a `<conv_id>.resume` marker when an active `/autopilot` session needs post-compaction resume.
2. Waits until `GetConversation` (`RUN_STATE_IDLE`) or local `http://127.0.0.1:7681/api/sessions` confirms the turn is idle (unknown session returns `None` to avoid premature mid-turn compaction).
3. Runs **`agy conversations compact --yes <conv_id>`**.
4. If `--resume-autopilot` or the `.resume` marker is active and `<repo_root>/.faserf-swarm/autopilot/session.json` is still `active` (and compaction was not skipped), resumes automatically via `POST /api/sdk/run` (or `ConversationService/CreateConversation`).

On local non-headless desktop TUIs, it falls back cleanly to displaying the copyable `Preserve:` block for `/compact`.

## CLI & MCP Reference

```bash
python3 scripts/suite_cli.py autopilot start "area:scrum 3h modernize" --cwd .
python3 scripts/suite_cli.py autopilot drain "bugs security" --cwd .
python3 scripts/suite_cli.py autopilot status --cwd .
python3 scripts/suite_cli.py autopilot stats --range 24h --format table
python3 scripts/suite_cli.py stats --range 24h --view autopilot
python3 scripts/suite_cli.py autopilot compact --conv-id <id> --dry-run
python3 scripts/suite_cli.py autopilot stop --cwd . --reason done
```

MCP tools: `suite_autopilot_start`, `suite_autopilot_next`, `suite_autopilot_complete_wave`, `suite_autopilot_status`, `suite_autopilot_stats`, `suite_autopilot_stop`, `suite_autopilot_compact`, `suite_scrum_propose_epic`, `suite_scrum_approve_proposal`.

## Unified Telemetry & Statistics

`autopilot_telemetry.py` writes redacted `category="autopilot"` events directly into the shared SQLite ledger (`telemetry_store.py` -> `telemetry.db`) and syncs automatically to PostgreSQL via `telemetry_pg_sync.py` with zero schema changes:

- **Actions recorded:** `session_start`, `session_stop`, `sanity_check`, `wave_complete`, `dev_deploy`, `automerge`, `proposal`, `rollback`, `account_rotation`, `compact`.
- **Aggregated metrics:** Efficiency score (`0–100` / `A–F`), waves OK/fail/skip (by domain, delivery mode, and execution backend), sanity approved/rejected + avg score, dev-deploy/auto-merge/proposal/rollback counts, input/output/saved tokens (exact `usage` or deterministic estimate) & USD, elapsed/wasted ms, quota burn %, and grouped problem types.
- **Surfaces:** `suite_cli.py autopilot stats`, `suite_cli.py stats --view autopilot`, `suite_autopilot_stats`, `suite_autopilot_status.stats`, Telegram finish summary, and the Settings UI (`suite-ui-stats.mjs` Overview bar + Swarm & Fleet Autopilot card).

## Example Prompts

### For `FaserF/repo-template`

```text
/autopilot 3h area:packages/faserf-agy-suite,packages/faserf-scrum-core Modernize code, fix bugs/security/CI invariants, expand tests, update docs/agy-suite, keep PRs for new features open and complex epics as Scrum proposals, use remaining Ultra quota down to 1% with zero paid credit burn and zero questions.
```

### For `FaserF/Cevlon` (`smarthome-launcher`)

```text
/autopilot 3h area:web/src/components/scrum,server/hermes_hub Fix bugs, security-guidance findings, Vite/Vitest warnings, and API auth parity, expand tests & docs, auto-merge green modernization/bug PRs, keep new-feature PRs open for review and complex epics on the Cevlon Scrum Board, drain remaining Ultra quota down to 1% with zero paid credits and zero questions.
```

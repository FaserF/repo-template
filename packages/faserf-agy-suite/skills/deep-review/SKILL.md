---
name: deep-review
description: Universal deep multi-surface code review, P0-P3 fix wave, optimization, atomic bot commit & live target smoke verification for all @FaserF repositories.
---

# `/deep-review` — Universal Multi-Surface Review, Fix & Live Verification

Use `/deep-review` on **any** `@FaserF` repository (single-language or polyglot monorepo) to execute a rigorous, token-efficient end-to-end audit, fix, optimization, and live verification pass.

## 1. Phase 0 — Polyglot Pre-Scan & Surface Sharding

1. Run the deterministic planner first (zero host tokens):

   ```bash
   python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" review plan [repo_path] --pillars all --mode deep-sharded
   ```

2. Confirm detected `repo_profile.archetypes` (e.g. `android-app`, `kotlin-desktop`, `rust`, `web-pwa`, `python-backend`, `docker-hub`, `plugin-platform`), `surface_shards`, and `verify_commands`.
3. Check `git status -sb` so uncommitted user changes or crash dumps (`core.*`) are handled deliberately.

## 2. Phase 1 — Parallel Audits (`subagent_hybrid` / `/fswarm`)

- Offload read-only pillar audits (`docs-readme`, `ci-tests-coverage`, `security-guard`, `feature-parity`) via `/fswarm` (`suite_cli.py review run --mode audit-only --format markdown`).
- Fan out **strictly disjoint** read-only `research` subagents per surface shard (e.g. `app+core`, `feature+plugins`, `server`, `web+desktop+e2e`, `ci+docs`).
- Check every shard for:
  - **P0 Security:** auth/proxy header bypass, sandbox escapes (`node:vm`, Rhino redirects), XSS (`innerHTML`), command/PowerShell injection, exported Android components & confused-deputy `file://` share targets, hardcoded tokens/PIN brute-force.
  - **P1 Runtime & Parity:** broken bindings, dead/orphan plugin manifests, duplicate receivers, SSRF, subprocess zombies/pipe deadlocks, `NonObservableLocale` (`Locale.getDefault()` in `@Composable`), missing `X-Telegram-Init-Data` / HA Ingress paths, WCAG 2.2 AA traps.
  - **P2 Hygiene & Standards:** `<= 500` lines per file, zero `raise e`, zero silent `except: pass`, explicit UTF-8 I/O, `asyncio.to_thread` for sync I/O inside `async def`, `@faserf/tokens@11` (`oklch()`), Late-2026 SHA-pinned CI actions & least-privilege permissions.
  - **P3 Efficiency & Docs:** unbounded locks/polling, main-thread cold-start I/O, stale module/plugin/version counts in README/ARCHITECTURE/docs.

## 3. Phase 2 — Deduplicated P0–P3 Fix Waves

- Merge and deduplicate findings into ordered waves by severity and dependency layer (upstream shared packages **first**, then app/core, features/plugins, server, web/desktop/e2e, CI/docs).
- Assign **disjoint directory ownership** to parallel fix subagents when editing > 2 surfaces.
- Preserve existing package IDs (upgrade compatibility) and public-repo privacy rules (`check-privacy.py`).
- Commit atomically as `faserf-hermes-agent[bot]` with explicit file staging (never `git add -A` / `git stash` / `git reset --hard` / `git push --force`) after **every completed wave**.

## 4. Phase 3 — Local Verification Gates

Run every applicable gate before pushing:
- Line-limit check (`<= 500` lines across first-party files)
- `scripts/check-privacy.py` & branding/plugin validators
- Language lint/typecheck/unit tests/builds (`ruff`, `pytest`, `tsc`, `vitest`, `vite build`, `./gradlew test* lint*`, `cargo test`, `node --test`)
- `sync-shared-specs.mjs --check`, `generate-agy-theme.mjs --check`, `build-suite-ui.mjs --check` (when editing `faserf-agy-suite`)

## 5. Phase 4 — Final Live Target Smoke Gate

Only **after** every fix wave and local gate is green, verify the real target adapter configured in `modules.swarm_review.live_adapters`:
- **Android (`android-live-ops`):** Build debug APK, install via `adb` (or MCPHub ADB) on the configured testbed, clear logcat, launch app, inspect key screens & new UI controls, and verify zero fatal exceptions/ANRs in `logcat -d *:E`.
- **Home Assistant (`ha-live-ops`):** Backup first, validate `ha core check`, inspect logs/repairs.
- **Jellyfin (`jellyfin-live-ops`):** Build/test, deploy (when authorized), restart, inspect logs.
- **Web/PWA:** Run Playwright smoke check when requested or browser checks enabled.

If live smoke testing uncovers a runtime bug, fix, re-verify locally, commit atomically, push, and re-run the live smoke gate until clean.

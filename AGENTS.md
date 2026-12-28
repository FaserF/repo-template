# AGENTS.md — `FaserF/repo-template`

> Generic engineering, Git safety, exception hygiene, UTF-8, `<= 500` line limits, Late-2026 toolchain standards,
> and bot identity (`faserf-hermes-agent[bot]`) live centrally in **[`faserf-agy-suite`](https://faserf.github.io/repo-template/docs/agy-suite/)**
> (`packages/faserf-agy-suite/`). Do not duplicate them here.

## 0. Output & Communication Contract

- Always reply in **English** (even if prompted in another language). Keep code/commits/PRs/logs English; preserve intentional i18n files.
- Keep responses **short, dense, and fluff-free** (no greetings, pleasantries, or recaps).
- **No `walkthrough.md` / walkthrough artifacts** unless explicitly requested; keep completion summaries brief in chat.
- **AI-read-optimized output:** Prefer compact bullets/KV, `path:line` refs, and exact commands/exit codes to save continuation tokens.
- **No redundant plan gates:** Ask remaining open questions once via `/grill-me` (`ask_question`), then execute immediately without a separate plan-approval pause.

## 1. Use `faserf-agy-suite` Features

- **Parallel / Hybrid Work & Audits (Token-Saving):** Always use **`/swarm-review`** (audits, UI/CI/parity reviews, fix passes) and **`/fswarm`** (native AGY `swarm` + OmniRoute, Paseo, Hermes & A2A; auto Zero-Host-Token DAG below 15% quota) whenever it meaningfully saves tokens or parallelizes non-trivial multi-module work.
- **Offloading & Delegation:** `/fleet`, `/delegate`, `/omniroute` (`auto/fast` triage), `/paseo` (async repo edits), `/ssh-remote`.
- **Knowledge & Preflight:** `/vector-memory`, `/prompt-playbooks`, `/repo-template-preflight`.
- **UI & Context:** `/suite-settings`, `@suite`, `@fswarm`, `@fleet`, `@memory`, `@ssh`, `@omniroute`, `suite_cli.py statusline`.
- **MCPHub & `gh` CLI:** Route external MCP tools via MCPHub (`$smart`); prefer `gh pr` / `gh run` / `gh issue`.
- **Public Repo Privacy:** Never commit personal domains, Tailscale/RFC1918 IPs, user-home paths, or secrets.

## 2. Repository SSoT Architecture

- **`packages/faserf-agy-suite/`:** Single source of truth for the Antigravity plugin (v1.8.0), MCP App UI (`ui/settings.html` generated from `frontend-template/shared-tokens/*.css`), `/autopilot`, `/fswarm`, `/swarm-review`, `hooks.json`, and toggleable skills/themes.
- **`frontend-template/`:** Centralized `@faserf/*` v11 lockstep suite (9 packages: `tokens`, `ui-core`, `ha-ui`, `addon-ui`, `astro-ui`, `jellyfin-ui`, `pwa-core`, `toolchain`, `update-client`).
- **`packages/`:** Python SDKs (5 packages: `faserf-addon-sdk`, `faserf-ha-templates`, `faserf-ai-core`, `faserf-update-core`, `faserf-ctl`), `FaserF.Jellyfin.Common` (.NET 10), and `faserf-agy-suite`.
- **`shared/`:** Cross-language specs and schemas (`ecosystem/`, `issue-reporter/`, `logging/`, `model_bridge/`, `notifications/`, `recommendation-spec/`).
- **`android-packages/` & `desktop-packages/`:** 34 Android/JVM Gradle modules (incl. `:design-tokens`, `:network-core`, `:ai-transport-core`) and 2 Desktop Kotlin/JVM modules (`:desktop-shell-core`, `:desktop-windows-core`).
- **`.github/workflows/reusable-*.yml`:** Fleet reusable workflows (`@v11`; 44 reusable, 72 total).
- **`scripts/fleet_sync/`:** Archetype-aware template & lean `AGENTS.md` synchronizer (`agents_md.py`).
- **`docs/agy-suite/`:** GitHub Pages documentation for `faserf-agy-suite`.

## 3. Verification & Self-Healing Plugin Rule

- **Plugin checks:**
  - `node packages/faserf-agy-suite/scripts/generate-agy-theme.mjs --check`
  - `node packages/faserf-agy-suite/scripts/build-suite-ui.mjs --check`
  - `node --test packages/faserf-agy-suite/tests/theme.test.mjs`
  - `pytest packages/faserf-agy-suite/tests tests/test_rules_frontmatter_and_hooks.py tests/test_fleet_sync_v5.py tests/test_fleet_sync_v6.py`
  - `ruff check packages/faserf-agy-suite/scripts packages/faserf-agy-suite/tests scripts/fleet_sync/agents_md.py`
- **Self-healing:** Fix plugin bugs directly in `packages/faserf-agy-suite/`, rebuild `ui/settings.html` if UI changed, verify tests, and push to `main` (owner) or open a focused PR.
- Automated agent identity: [Hermes Agent GitHub App](https://github.com/apps/faserf-hermes-agent).

---
title: "Configuration, Settings UI & Auth"
description: "Configure FaserF AGY Suite via the MCP App Settings UI, CLI, config.json, HA OIDC SSO PKCE login, or Home Assistant Add-on options."
---

# Configuration, Settings UI & Auth

All runtime configuration lives in a single private file outside version control:

- **Settings:** `~/.gemini/config/faserf-agy-suite/config.json` (respects `AGY_SUITE_DATA_DIR` / `AGY_GEMINI_DIR`)
- **Credentials & OIDC Tokens:** `~/.gemini/config/faserf-agy-suite/auth.local.json` (`0600` on POSIX)

## 1. Interactive MCP App Settings UI

Open **FaserF AGY Suite** from Antigravity's side pane (`+`) or sidebar, or run `/suite-settings`.
The panel provides 8 live tabs:

1. **Overview** — platform, skills count, `/fswarm` mode, fleet nodes, issue reporter state, live **Doctor**, and `statusLine` snippet.
2. **Swarm & Fleet** — `fswarm` execution mode (`hybrid` / `subagent_hybrid` / `zero_host_dag`), low-quota threshold, auto-wake, `/swarm-review` (`7+3` pillars incl. `efficiency-power` & `android-live-ops`, `deep-sharded` / `ui-multiplatform` modes, archetype auto-select, browser checks, stall monitor, final reviewer), live fleet node probe (`suite_fleet_status`), and node CRUD.
3. **Services & Auth** — MCPHub, OmniRoute, Paseo, OpenCode, Vector Memory URLs/tokens (never echoed back) + **Sign in with HA OIDC SSO** (PKCE browser login).
4. **Optimizer & Fallback** — toggle Emergency Relay (`off` / `omniroute` / `paseo`), OmniRoute Prompt Optimizer, and lossless caveman compression.
5. **Logs & Issues** — unified BE/FE log ring buffer viewer + opt-in GitHub Issue Reporter (`preview` / `comment_on_duplicate` / `auto_submit`, Device Flow / PAT, outbox flush).
6. **Skills** — live ON/OFF checkbox for every single one of the 33 bundled skills + *Reset to Recommended*.
7. **SSH & Transport** — switch `mcphub-first` vs `ssh-first` transport and view/manage discovered hosts & approval gates.
8. **Theme** — opt-out `repo_scaffold` defaults (`FaserF/repo-template`, visibility), toggle `themes/*.json` ↔ `themes.disabled/`, and pick `faserf-dark`, `faserf-light`, or `faserf-oled`.

## 2. Key Module Config Paths (`modules.*`)

| Section | Keys & Purpose |
|---|---|
| `modules.fswarm` | `mode` (`hybrid` \| `zero_host_dag`), `low_quota_threshold_pct` (`15`), `auto_wake_nodes` (`true`), `paseo_provider`, `default_wake_tool`, `fleet_dispatch_tool`, `hermes_tool`, `max_load_ratio` (`4`). |
| `modules.swarm_review` | `default_mode` (`autopilot` \| `deep-sharded` \| `ui-multiplatform` \| `confirm-plan` \| `audit-only`), `auto_select_by_archetype` (`true`), `auto_deep_sharded_surfaces` (`3`), `enable_browser_checks` (`true`), `enable_monitor` (`true`), `enable_final_reviewer` (`true`), `live_adapters` (`ha`/`jellyfin`/`seerr`/`android`). Includes all 7 core pillars (`ui-ux-motion`, `security-guard`, `docs-readme`, `feature-parity`, `bugs-logic-flow`, `ci-tests-coverage`, `efficiency-power`) plus 3 specialist live pillars (`ha-live-ops`, `jellyfin-live-ops`, `android-live-ops`). `deep-sharded` splits polyglot monorepos across disjoint surfaces; `ui-multiplatform` shards `ui-ux-motion` across detected UI surfaces (`web-pwa`, `android-tv-phone`, `desktop-compose`, `shared-designsystem`) with Android TV D-pad and Compose Desktop `xvfb` checks. |
| `modules.repo_scaffold` | `enabled` (`true`, opt-out), `template_repo` (`FaserF/repo-template`), `default_visibility` (`private` \| `public`). Drives `suite_cli.py scaffold` and `suite_scaffold_repo`. |
| `modules.issue_reporter` | `enabled` (`false`, opt-in), `mode` (`preview` \| `comment_on_duplicate` \| `auto_submit`), `repo`, `github_device_client_id`. |

## 3. HA OIDC SSO (PKCE Web Login & Headless CLI)

Public-repo safe: zero `clientSecret` required. Uses Authorization Code + PKCE (`S256`) with a loopback callback.

```bash
# Desktop browser sign-in
python3 scripts/suite_cli.py auth login \
  --issuer https://auth.example.com \
  --client-id your-public-client-id

# Headless / Docker / CI token setup
printf '%s' "$MCPHUB_TOKEN" | python3 scripts/suite_cli.py auth set-service mcphub \
  --url https://mcphub.example.com/mcp/\$smart --token-stdin

# Redacted status check (never prints raw tokens)
python3 scripts/suite_cli.py auth status
```

An `auth.json.example` template is also bundled so deployments can register a native Antigravity Plugins Manager OAuth2 entry locally without committing secrets.

## 4. Environment Variables (Docker / HA Add-on Overrides)

| Variable | Config Path | Default |
|---|---|---|
| `AGY_FASERF_THEME` | `modules.theme.enabled` | `true` (opt-out) |
| `AGY_VECTOR_QUERY_ENABLED` | `modules.memory.enabled` | `true` |
| `AGY_VECTOR_SYNC_ENABLED` | `modules.memory.sync_enabled` | `false` (opt-in) |
| `AGY_FASERF_OFFLOAD` | `modules.offload.enabled` | `true` |
| `AGY_FASERF_FLEET` | `modules.fleet.enabled` | `true` |
| `AGY_PROMPT_OPTIMIZER_ENABLED` | `modules.prompt_optimizer.enabled` | `false` |
| `AGY_RELAY_MODE` | `modules.relay.mode` | `off` |
| `AGY_SUITE_PLATFORM` | `platform` | `agy` |
| `MCPHUB_URL` / `MCPHUB_TOKEN` | MCPHub gateway | `""` |
| `OMNIROUTE_URL` / `OMNIROUTE_API_KEY` | OmniRoute `/v1` router | `""` |
| `PASEO_URL` / `PASEO_TOKEN` | Paseo daemon | `""` |
| `OIDC_ISSUER_URL` / `OIDC_CLIENT_ID` | HA OIDC SSO | `""` |

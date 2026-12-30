---
name: log-audit
description: Cross-host live runtime log analysis & autopilot auto-fix for Home Assistant, Jellyfin, ShieldDNS, AegisBot, and Cevlon across ha, oracle, and dell.
---

# `/log-audit` — Cross-Host Live Runtime Log Audit & Autopilot Fix

Run `/log-audit` to inspect live runtime logs across all hosts where interfaces run (`ha`, `oracle`, `dell`), evaluate 4 mandatory logging criteria, and automatically fix findings in autopilot mode (repos + tests + commit/push + backup-first live config fixes & service restarts).

## Usage

- **All enabled areas (default when no area filter is passed):** `/log-audit`
- **Single or multiple areas:** `/log-audit ha`, `/log-audit jellyfin`, `/log-audit shielddns`, `/log-audit aegisbot`, `/log-audit cevlon`, or `/log-audit ha,shielddns`
- **Read-only override:** `/log-audit --mode audit-only` (skips autofix edits & restarts)
- **CLI:**

  ```bash
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" logs audit --format markdown
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" logs audit --area jellyfin --mode audit-only --format markdown
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" logs audit --area ha,shielddns --window-hours 24 --max-lines 500
  python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" logs audit --dry-run --format markdown
  ```

- **MCP:** `suite_logs_audit` (optional: `area`, `hosts`, `mode`, `window_hours`, `max_lines`, `dry_run`)
- **`/swarm-review` integration:** `suite_cli.py review run --mode log-audit`

## 4 Evaluated Criteria

1. **`logged_correctly`** — Active services emit valid output, probes succeed, no empty streams where output is expected, and zero potential unredacted secret patterns.
2. **`uniform_central`** — Docker log drivers belong to `central_sink.expected_docker_drivers`, `json-file` rotation (`max-size` + `max-file`) is configured when `require_log_rotation: true`, and log format is consistently structured (`json`, `ha`, `serilog`, `syslog`, or ISO timestamps).
3. **`no_errors`** — Zero `ERROR` / `CRITICAL` / `FATAL` / `Traceback` / unhandled exception entries inside the configured time window (deduplicated by normalized signature).
4. **`no_warnings`** — Zero `WARNING` / `WARN` / `DeprecationWarning` entries after applying global & per-area `ignore_patterns` (deduplicated by normalized signature).

## Default Cross-Host Area Map (Freely Configurable)

- **`ha`** — HA Core + all FaserF `custom_components` (auto-discovered via `manifest.json`) + HA Supervisor/DNS + FaserF HA add-ons on `ha`, plus HA bridges (`mcphub`, `hermes`) on `oracle` and AGY suite logs on `dell`.
- **`jellyfin`** — `jellyfin` server + FaserF plugins + `jellyseerr` on `oracle`, companion media workers (`dell-tdarr-node`, `dell-sabnzbd`, `anime-render-worker`) on `dell`, and `jellyha` integration on `ha`.
- **`shielddns`** — `shielddns` container on `oracle`, ShieldDNS HA add-on + `shielddns` integration on `ha`, and DNS client interface probe on `dell`.
- **`aegisbot`** — `aegisbot`, `cevlon-hub`, `hermes`, `mcphub` on `oracle`, `aegisbot` integration + AGY add-on on `ha`, and `antigravity-remote` + `paseo` on `dell`.
- **`cevlon`** — `cevlon-hub` + `hermes-android-virtual` on `oracle`, `ha-cevlon` integration on `ha`, and AGY suite logs on `dell`.

## Autopilot Execution Protocol (`mode: "autofix"`)

1. Run `suite_logs_audit` (via MCP or `suite_cli.py logs audit --format json`) with the requested area filter (or empty for all areas).
2. Review `criteria`, deduplicated `findings` (`P0`–`P3`), and `autofix_plan`.
3. For each finding:
   - Fix root causes in the affected Git repository (`repo_hint`), add/update targeted tests, verify locally, commit as `faserf-hermes-agent[bot]`, and push.
   - For logging config / rotation / live runtime fixes, run the area's `backup_command` first (when configured), apply the change, run `verify_command` (e.g. `ha core check`), and restart the affected service only if `allow_live_restart: true`.
4. Re-run `suite_logs_audit` on the affected area(s) and confirm errors/warnings are resolved and all 4 criteria show `PASS`.

## Configuration (`modules.log_audit` in `config.json` & Settings UI)

All settings are freely configurable via `/suite-settings` → **Logs & Issues** → **Cross-Host Log Audit** or directly in `~/.gemini/config/faserf-agy-suite/config.json`:

- `enabled`, `default_mode` (`"autofix"` | `"audit-only"`)
- `window_hours` (default `24`), `max_lines_per_source` (default `500`), `dedup_enabled` (default `true`)
- `check_central_logging`, `check_uniform_format`, `allow_live_config_edit`, `allow_live_restart`
- `ignore_patterns` (global & per-area regex/substring suppressions)
- `central_sink` (`expected_docker_drivers`, `require_log_rotation`, `check_suite_logs_jsonl`, `suite_logs_containers`)
- `areas.<name>` (`enabled`, `hosts`, `sources`, `repo_map`, `backup_command`, `verify_command`, `restart_command`)

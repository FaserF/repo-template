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
The panel provides 6 live tabs:

1. **Overview** — platform, active relay banner, enabled skills count, memory/optimizer/theme status, OIDC state.
2. **Services & Auth** — MCPHub, OmniRoute, Paseo, OpenCode URLs/tokens (never echoed back) + **Sign in with HA OIDC SSO** (PKCE browser login).
3. **Relay & Optimizer** — toggle Emergency Relay (`off` / `omniroute` / `paseo`), OmniRoute Prompt Optimizer, and lossless caveman compression.
4. **Skills** — live ON/OFF checkbox for every single one of the 33 bundled skills + *Reset to Recommended*.
5. **SSH & Fleet** — switch `mcphub-first` vs `ssh-first` transport and view discovered hosts & approval gates.
6. **Theme (Opt-Out)** — toggle `themes/*.json` ↔ `themes.disabled/` and pick `faserf-dark`, `faserf-light`, or `faserf-oled`.

## 2. HA OIDC SSO (PKCE Web Login & Headless CLI)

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

## 3. Environment Variables (Docker / HA Add-on Overrides)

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

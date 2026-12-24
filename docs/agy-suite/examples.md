---
title: "Examples & Workflows"
description: "Practical examples for Emergency Relay, OmniRoute Prompt Optimizer, Fleet/A2A, Direct SSH, Vector Memory, Theme opt-out, and Cross-Platform Sync."
---

# Examples & Workflows

## 1. Lossless OmniRoute Prompt Optimizer (ToS-Safe)

Runs strictly inside Antigravity's documented `PreInvocation` hook and only accepts `auto/*` or `smart/*` OmniRoute router cascades:

```bash
# Enable globally (opt-in or opt-out per config.json)
python3 scripts/suite_cli.py config set modules.prompt_optimizer.enabled true
python3 scripts/suite_cli.py config set modules.prompt_optimizer.caveman_mode true
python3 scripts/suite_cli.py config set modules.prompt_optimizer.cascade '["auto/fast","auto/smart"]'

# Test locally
python3 scripts/suite_cli.py optimize \
  "Hey could you please take a careful look at src/auth.py line 42 and tell me why token refresh fails with HTTP 401?" --force
```

All file paths, line numbers, identifiers, URLs, flags, and error codes are preserved verbatim; on timeout or network error the hook passes the prompt through untouched.

## 2. Emergency Quota Relay Mode

Use when Antigravity quota runs low or reaches zero:

```bash
# In-session slash toggles
/relay-omniroute     # Forward every prompt via ultra-lean omniroute-relay subagent
/relay-paseo         # Delegate every prompt via paseo-relay subagent
/relay-off           # Return to normal host model

# True zero-quota CLI fallback (0 Antigravity quota consumed!)
python3 scripts/suite_cli.py relay --target omniroute "Summarize these pytest failures and propose a patch"
python3 scripts/suite_cli.py relay --target paseo "Fix the failing unit test in tests/test_auth.py"
```

## 3. Direct SSH & Fleet Routing

```bash
python3 scripts/suite_cli.py ssh hosts
python3 scripts/suite_cli.py ssh exec oracle "docker ps --format '{{.Names}}\t{{.Status}}'"
python3 scripts/suite_cli.py ssh exec dell "df -h /"

python3 scripts/suite_cli.py fleet status
python3 scripts/suite_cli.py fleet route "Run full Android Gradle release build"
```

## 4. Toggle Individual Skills & Opt-Out Theme

```bash
python3 scripts/suite_cli.py skills list
python3 scripts/suite_cli.py skills enable playwright-e2e-verification
python3 scripts/suite_cli.py skills disable docker-komodo-ops
python3 scripts/suite_cli.py skills reset-defaults

python3 scripts/suite_cli.py theme disable
python3 scripts/suite_cli.py theme enable
python3 scripts/suite_cli.py theme variant faserf-oled
```

## 5. Cross-Platform SSoT Sync (OpenCode / Paseo / Kilo)

Export active skills and a loop-safe `AGENTS.md` (so Paseo never delegates to itself):

```bash
python3 scripts/suite_cli.py sync-platforms --platform opencode --target ~/.config/opencode
python3 scripts/suite_cli.py sync-platforms --platform paseo --target ~/.config/paseo
python3 scripts/suite_cli.py sync-platforms --platform kilo --target ~/.config/kilo
```

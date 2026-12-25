---
id: homeassistant/ha-instance-operations
title: Home Assistant 2026.12+ Live Instance Operations & Dashboards
category: homeassistant
summary: Safely inspect, repair, automate, and polish a live or dev Home Assistant 2026.12+ OS instance via ssh ha, ha-api --compact, and MCPHub.
recommended_for: [ha-config, ha-integration, ha-addon]
replaces:
  - homeassistant/HA_Antigravity_Protocol.md
  - homeassistant/antigravity_setup_guide.md
---

# Playbook: Home Assistant `2026.12+` Live Instance Operations & Dashboards

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect read-only entity/log state silently before proposing live mutations.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target Instance, Backup Gate & Operational Goal:**
  1. **Target Environment:** Dev Home Assistant instance/add-on (`(Recommended)` for destructive/experimental tests) or production HA OS (`ssh ha` / versioned `homeassistant` config repo)?
  2. **Actor & Git Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for versioned config & any shared `FaserF/repo-template` theme/card helpers) or contributor PR mode?
  3. **Backup & Safety Confirmation:** For live production mutations, confirm a recent HA backup exists (or trigger one first) and confirm the exact scope (dashboard UX, automation/script refactor, entity/log repair, or dev add-on debugging).
- **Round 2 — UX / Automation Design Choices:**
  1. **Dashboard Tiering (When UI-Related):** Tier-1 high-WAF main view (essential lighting, climate, security, media) vs. Tier-2 diagnostics/admin subviews (`!include` modular YAML files `<= 500` lines)?
  2. **Reusable Theme / Card Extraction:** Confirm syncing shared themes/tokens via `@faserf/tokens@11` / `@faserf/ha-ui` in `FaserF/repo-template`.

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Shared Lovelace theme tokens, custom panel components (`@faserf/ha-ui`), and integration/add-on diagnostics must be maintained centrally in **`FaserF/repo-template`** rather than hand-tuned per installation. If a shared token or HA helper is missing, add it to **`FaserF/repo-template` first** (**direct to `main` if owner `FaserF`; via PR for everyone else**).
- **Tooling Routing:**
  - **Token-Efficient Live Inspection:** Prefer `ha-api states --compact <filter>`, `ha-api logs --tail 30 --level error`, `ssh ha`, and **MCPHub MCP** (`$MCPHUB_URL`) for Home Assistant / Playwright inspection.
  - **Local `gh` CLI:** Use `gh pr`, `gh issue`, `gh run` locally for versioned HA config and companion integration repositories.

## 3. Execution Blueprint & Dec 2026 (`v11`) Standards

1. **Modular YAML & `<= 500`-Line Split:**
   - Keep `configuration.yaml`, `ui-lovelace.yaml`, `automations.yaml`, and `scripts.yaml` modular via `packages/` and `dashboards/views/*.yaml` (`!include`), keeping files concise and readable.
2. **Resilient Automations & High-WAF Dashboards:**
   - Guard automations against `unavailable` / `unknown` entity transitions, startup races, and offline devices; prefer `mode: single` / `restart` / `queued` explicitly with meaningful `id` and `alias`.
   - Design Tier-1 views with clear status chips, offline-aware fallback states, and `@faserf/tokens@11` theme variables.
3. **Config Validation & Redacted Diagnostics:**
   - Validate configuration (`ha core check` / YAML schema check) before reloading services; never commit real `secrets.yaml` values, personal domains, or internal IPs to public repositories.

## 4. Verification Checklist

- [ ] HA configuration check passes with zero errors and `ha-api logs --tail 30 --level error` shows no new exceptions after reload.
- [ ] Modified YAML/Python files pass lint/privacy checks and stay within line limits.
- [ ] Changes in versioned repositories are committed cleanly and pushed/PR'd per agreed delivery mode.

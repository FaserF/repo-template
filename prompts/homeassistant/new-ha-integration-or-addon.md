---
id: homeassistant/new-ha-integration-or-addon
title: New Home Assistant 2026.12+ Integration or Add-on
category: homeassistant
summary: Build or upgrade a Platinum-grade Home Assistant 2026.12+ custom integration (faserf-ha-templates) or HA add-on (faserf-addon-sdk) wired to repo-template v10.
recommended_for: [ha-integration, ha-addon]
replaces:
  - homeassistant/new_homeassistant_addon.md
---

# Playbook: New Home Assistant `2026.12+` Integration or Add-on

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — never assume hardcoded project names or outdated HA APIs.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target Type, Slug & Ownership:**
  1. **Deliverable Type:**
     - `(Recommended for device/API/service bridges)` Home Assistant Custom Integration (`ha-<slug>`, `custom_components/<domain>/`)
     - `(Recommended for containerized daemons/Web UIs)` Home Assistant Add-on (`hassio-addons/<slug>/` or standalone `ha-addon` repo)
  2. **Target Repository, Name & Domain/Slug:** Confirm repository (`FaserF/ha-<slug>` or `FaserF/hassio-addons`), human-readable name, and domain/slug.
  3. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main`/`master` + `fleet.yml` registration + direct `FaserF/repo-template` `main` updates if SDK features are needed) or contributor PR mode?
- **Round 2 — Connectivity, UI Panel & MCP/Diagnostics:**
  1. **Connectivity & Categories (2026.12+ `manifest.json`) / Add-on Ingress:** Confirm HA Core `categories` (1–3 valid slugs) and `connectivity` slug(s), or add-on Ingress port + `X-Forwarded-Prefix` Web UI (`@faserf/ha-ui` / `@faserf/addon-ui`).
  2. **Optional Capabilities:** Self-update entity (`faserf-update-core`), opt-in Streamable HTTP MCP endpoint (`docs/mcp-server-standard.md`), or repair flows (`diagnostics.py` redaction)?

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Build on `faserf-ha-templates` (base coordinator, config flow helpers, `logging_base`, test fixtures), `faserf-addon-sdk` (`logging_utils`, ingress/options helpers), `@faserf/ha-ui` / `@faserf/addon-ui` (`v10`), `shared/api_client/`, and thin `reusable-*.yml@v10` workflows.
- **Upstream Missing SDK/UI Helpers:** If you need a new coordinator helper, repair helper, Ingress middleware, or Lit component usable by other HA integrations/add-ons, implement it in **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open an upstream PR for everyone else** — then consume it downstream.
- **Tooling Routing:** Use **local `gh` CLI** (`gh repo`, `gh pr`, `gh run`, `gh release`) locally, and **MCPHub MCP** (`$MCPHUB_URL`) + `ssh ha` / dev HA instance (`ha-api --compact`) for live smoke tests.

## 3. Execution Blueprint & Home Assistant `2026.12+` Standards

1. **Custom Integration Standards (`ha-integration`):**
   - `manifest.json`: Include valid 2026.12+ `categories` (primary first, no parent+child duplicates) and `connectivity` slugs (omit both for `entity`/`system` types).
   - `hacs.json`: Set `"homeassistant": "2026.12.0"` when using 2026.12+ APIs; wrap GitHub-only README badges/install blocks in `<!-- ha-marketplace:exclude-start -->` / `<!-- ha-marketplace:exclude-end -->`.
   - Coordinator & Auth: Raise `UpdateFailedUnreachable` **only** for connection/timeout/unreachable errors, `UpdateFailed` for parse/rate-limit/unexpected errors, and `ConfigEntryAuthFailed` for auth failures (with reauth flow).
   - Diagnostics & Entities: Define `ISSUE_KEYS_TO_REDACT` in `diagnostics.py` whenever repair issues exist; note `UpdateEntity` already inherits `RestoreEntity` (place `UpdateEntity` before `RestoreEntity` if explicitly listed to preserve Python MRO).
2. **Add-on Standards (`ha-addon`):**
   - Complete `config.yaml` (strict schema, multi-arch `aarch64`/`amd64`, `ingress: true`, `init: false`), `build.yaml`, S6/entrypoint scripts, `DOCS.md`, and EN/DE `translations/`.
   - Honor **`X-Forwarded-Prefix`** first with `X-Ingress-Path` fallback (`X-Ingress-Path` removed in 2027.12).
3. **Code Hygiene:**
   - All files `<= 500` lines (target `< 250`), strict `mypy` + `ruff`, EN/DE `strings.json` & `translations/`, `raise ... from err`, and zero `except: pass`.

## 4. Verification Checklist

- [ ] `pytest` suite (`pytest-homeassistant-custom-component` or add-on API tests) covers config flow, coordinator error states, diagnostics redaction, and entities/endpoints.
- [ ] `ruff check`, `mypy`, and frontend panel build (`npm run build` where present) pass with zero errors.
- [ ] Smoke-tested on HA dev instance / dev add-on (`ha-api states --compact`, `ha-api logs --tail 30 --level error`) when applicable; zero privacy leaks.

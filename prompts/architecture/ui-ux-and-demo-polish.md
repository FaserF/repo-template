---
id: architecture/ui-ux-and-demo-polish
title: UI/UX Token Design System & Ephemeral Demo Polish
category: architecture
summary: Build or upgrade frontends with @faserf/tokens v11 oklch design tokens, WCAG 2.2 AA accessibility, Playwright verification, and optional demo modes.
recommended_for: [web, ha-integration, ha-addon, jellyfin-plugin, android-app, flutter]
replaces:
  - roles/ui_ux_profi.md
  - tasks/better_demo_mode.md
---

# Playbook: UI/UX Token Design System & Ephemeral Demo Polish

## 1. Mandatory Interactive `/grill-me` Intake

> [!IMPORTANT]
> **Always interview first — inspect `package.json`, existing UI kits, and theme tokens before asking.**
> Use `ask_question` (or numbered multiple-choice options with `(Recommended)` defaults).

- **Round 1 — Target, Ownership & UI Surface:**
  1. **Target Repository & Surface:** Which `@FaserF` repository and frontend target (`@faserf/ha-ui` Lit panel, `@faserf/addon-ui`, React 19 SPA, Astro 7.5+ `website-template`, Jetpack Compose, or Jellyfin UI)?
  2. **Actor & Delivery Mode:** Repository owner `FaserF` (`(Recommended)` direct push to `main` for shared `@faserf/*` UI/token additions + agreed target delivery) or contributor PR mode?
  3. **Primary Goal:** Full `@faserf/tokens@11` migration & visual polish, UX simplification/accessibility audit, or adding an interactive Demo/Playground mode?
- **Round 2 — Visual Direction & Demo Scope:**
  1. **Theme & Density:** Default `FaserF` dark/light + OLED parity, brand preset, and mobile/TV/desktop viewport priorities (`375px` mobile through `1920px+` TV/desktop)?
  2. **Demo / Simulation Mode:** None, stateless static showcase (`HaMockStudio` / offline playground), or dual ephemeral in-memory demo mode with auto-rotated credentials and clear `"Demo Simulation Active"` banner?

## 2. Template-First Centralization & Tooling Mandate

- **Centralize via `FaserF/repo-template` First:** Consume `@faserf/tokens@11` (DTCG `oklch()`), `@faserf/ui-core`, `@faserf/ha-ui`, `@faserf/addon-ui`, `@faserf/astro-ui`, `@faserf/jellyfin-ui`, `@faserf/pwa-core`, or `android-packages/*` Compose tokens. Hardcoded hex colors and inline style sprawl are prohibited where `@faserf` tokens apply.
- **Upstream Missing Components/Tokens:** If a reusable card, layout primitive, theme token, or mock studio widget is missing in `FaserF/repo-template` (`frontend-template/`, `website-template/`, or `android-packages/`), implement it in **`FaserF/repo-template` first** — **push directly to `main` if repository owner (`FaserF`), or open a PR for everyone else** — then consume it downstream.
- **Tooling Routing:** Use **local `gh` CLI** for GitHub releases/packages/PRs and **MCPHub MCP** (`$MCPHUB_URL`) for Playwright browser checks, Chrome DevTools a11y/CLS audits, or ADB `:5555` UI screenshots.

## 3. Execution Blueprint & Dec 2026 (`v11`) Standards

1. **Tokenized Visual Hierarchy & Four-State Async Views:**
   - Every data view must cleanly model **Loading** (skeleton), **Empty** (actionable guidance), **Error** (redacted diagnostic + retry), and **Populated** states.
   - Maintain strict **WCAG 2.2 AA** contrast across light, dark, and OLED themes, keyboard/D-pad focus rings, semantic landmarks, and `prefers-reduced-motion` support.
2. **Safe Ephemeral Demo Mode (When Selected):**
   - Generate ephemeral in-memory demo sessions/events on startup or toggle without mutating production databases or committing static credentials; display a prominent simulation banner with one-click reset.
3. **Zero Layout Shift & Clean Bundles:**
   - Keep source files `<= 500` lines, run `scripts/check_css_tokens.mjs` where configured, and respect brotli bundle budgets.

## 4. Verification Checklist

- [ ] `npm run build`, `npm run typecheck`, `npm test` (or Gradle Compose tests) pass cleanly.
- [ ] Responsive & accessibility verification run via Playwright / `reusable-ui-audit.yml` at mobile (`375px`) and desktop (`1280px+`) widths with zero console/page errors.
- [ ] Zero hardcoded secrets, personal URLs, or unapproved inline hex values.

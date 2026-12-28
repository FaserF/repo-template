# ADR-001: Fleet-Wide FaserF v12.3 UI/UX Unification Contract

- **Status:** Accepted
- **Date:** 2026-12-27

## Context

Across the FaserF fleet (`repo-template`, `FaserF/Cevlon`, standalone apps, Home Assistant panels, add-ons, and Jellyfin plugins), navigation depth, settings taxonomy, theme presets, and status banners diverged, forcing users to re-learn controls per product.

## Decision

Standardize shared tokens, navigation shells, settings specifications, and collapsible plugin UIs in `FaserF/repo-template` as the single source of truth:

- `shared/settings-spec/settings-top-menu-spec.json` and `frontend-template/ui-core/src/settings-pillars.ts` define the universal 4-group Settings taxonomy (`general`, `appearance`, `connections`, `advanced`, plus optional platform `OS_SETTINGS`).
- `frontend-template/addon-ui/{ResponsiveAppShell.tsx,FloatingDock.tsx,LiquidMeshBackdrop.tsx}` enforce a single status pill slot, `maxTabs = 4`, and calm static backdrop defaults (`enabled = false` / `animated = false`).
- `frontend-template/jellyfin-ui/faserf-jellyfin-ui.css` provides `details.fj-section-group` collapsible groups and `.fj-sticky-save` bottom save bars.
- Android (`design-tokens`, `settings-ui`, `compose-designsystem`) and Desktop (`desktop-shell-core`) mirror the same 4-group settings and calm surface defaults while keeping legacy enum/export names for compatibility.

## Consequences & Proof

- All downstream repos consume identical tokens and interaction patterns without per-app drift.
- Verified in `FaserF/repo-template` (`664d4b0e`), `FaserF/Cevlon` (`59427922`), `FaserF/hassio-addons` (`23eebd31`), `FaserF/ShieldDNS` (`3991d5c`), `FaserF/fabiseitz.de` (`9a9eaba`), 4 Jellyfin plugins (`7a4e11d`, `2df172f`, `7aa8933`, `5eb8e9e`), and HA shared-token repos.

# BDR-002: Cognitive Budget and Four-Destination Navigation

- **Status:** Accepted
- **Date:** 2026-12-27

## Context

Overcrowded sidebars, icon-only controls, stacked banners, and unbounded TV carousels made apps feel tiring and obscured primary actions.

## Decision

- Cap primary navigation to at most **4 labeled primary destinations** (`Home · Media · Control · Apps` on hubs; `<= 4` domain tabs on single-purpose apps) plus persistent `Search` (`Cmd+K`/`Ctrl+K`) and `Settings`.
- Require visible text labels on all navigation destinations and non-universal icons (icon-only allowed only for Close, Back, Search, and Play/Pause transport controls with accessible labels).
- Limit chrome to **1 header status pill + 1 unified mini-player**, **1 primary CTA per view**, `hideUnavailableFeatures = true` by default, and Android TV Home to **Hero + 3 horizontal rows** (`4` visible defaults).
- Group Settings into **4 top-level sections**: `General`, `Appearance`, `Connections`, `Advanced`.

## Consequences & Proof

- Lower cognitive load and consistent muscle memory across every FaserF product.
- Enforced via `SettingsTopPillarTest`, `TvHomeChannelsConfigTest`, `web/src/__tests__/v12_3_ux_contract.test.ts`, and Jellyfin `details.fj-section-group` + `.fj-sticky-save`.

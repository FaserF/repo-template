# ADR-002: Universal Three-Mode Appearance with Pure Black (OLED)

- **Status:** Accepted
- **Date:** 2026-12-27

## Context

Legacy presets mixed overlapping ambient glass, parallax, 3D hover tilt, and inconsistent theme names across web, Flutter, Android, Desktop, and HA panels.

## Decision

Standardize every FaserF surface on three core appearance modes:

- `Light`
- `Dark`
- `Pure Black (OLED)` (`#000000` canvas, elevated near-black surfaces, crisp subtle borders, zero blur)

Default ambient motion and 3D hover tilt are disabled (`usesAmbientMesh = false`), with full `prefers-reduced-motion` support and ecosystem accents preserved via `@faserf/tokens` and `faserf_tokens.dart`.

## Consequences & Proof

- Predictable legibility, OLED power savings, and reduced visual noise across mobile, TV, desktop, and web.
- Proved by `frontend-template/shared-tokens/faserf-themes.css`, `faserf_tokens.dart`, `FaserfEcosystemLookTest`, and `web/src/__tests__/v12_3_ux_contract.test.ts` in `FaserF/Cevlon`.

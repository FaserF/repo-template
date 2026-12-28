# BDR-001: Sober Copy and Brand-Neutral Primary UI

- **Status:** Accepted
- **Date:** 2026-12-27

## Context

Primary UI screens across FaserF products previously surfaced exaggerated marketing phrasing, poetic labels, low-level plumbing terms, and third-party product/trademark names outside setup forms.

## Decision

- Keep FaserF project names (`Hermes`, `Antigravity`, `NexScore`, `SwitchCraft`).
- Remove third-party product and trademark names outside `Settings -> Connections` setup fields and `Credits / Third-Party Notices`.
- Replace exaggerated, futuristic, or jargon labels (`AI Guardian`, `Anomaly Beacon`, `Spatial Depth`, `Super-App`, `Liquid Glass`, `Immersive Mesh`) with plain, realistic descriptions (`Threat Protection`, `Query Activity`, etc.).
- Keep technical diagnostics and raw plumbing controls under `Settings -> Advanced` rather than primary workflows.

## Consequences & Proof

- Calmer, clearer, and more trustworthy product copy across web, mobile, desktop, add-ons, and plugins.
- Verified across Wave 1–4 commits (`664d4b0e`, `59427922`, `3991d5c`, `23eebd31`, `5eb8e9e`, `7a4e11d`).

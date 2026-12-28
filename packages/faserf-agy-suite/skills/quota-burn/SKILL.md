---
name: quota-burn
description: Alias for /autopilot drain — cleanly finishes open topics and atomic high-ROI fixes inside remaining Ultra subscription % down to 1.0% with zero paid credit burn.
---

# `/quota-burn` — Ultra Last-% Topic-Closing Mode

Aliases `/autopilot drain`.

## Behavior

1. Starts via `suite_cli.py autopilot drain "<args>"` (or MCP `suite_autopilot_start(args="/quota-burn <args>")`).
2. Prioritizes in-flight Cevlon Scrum cards, failing CI runs, and atomic 1–2 file fixes using 90%+ external `/fswarm` offload (`OmniRoute`, `AGX`, `Hermes`, `Paseo`).
3. Strictly forbids paid overage credit burn and stops cleanly with zero dirty files once active subscription quota hits `<= 1.0%` (default `burn_floor_pct`).
4. Never asks user questions; records completed topics and lessons in Cevlon Scrum Board & PostgreSQL `pgvector`.

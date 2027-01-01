# Third-Party Notices (`faserf-agy-suite`)

This plugin bundles selected optional (opt-in, disabled by default) third-party skills under `skills.disabled/`. Each bundled skill retains its original upstream `LICENSE` file in its directory:

- `apple-design` — upstream license retained in `skills.disabled/apple-design/LICENSE`
- `design-taste-frontend` — upstream license retained in `skills.disabled/design-taste-frontend/LICENSE`
- `emil-design-eng` — upstream license retained in `skills.disabled/emil-design-eng/LICENSE`
- `fix-layout-shift` — upstream license retained in `skills.disabled/fix-layout-shift/LICENSE`
- `frontend-design` — upstream license retained in `skills.disabled/frontend-design/LICENSE.txt`
- `impeccable` — upstream license & notices retained in `skills.disabled/impeccable/LICENSE` and `NOTICE.md`
- `reverse-engineer-anything` — optional reverse-engineering skill (no official Antigravity Marketplace plugin available; check upstream provider for updates)
- `mcp-builder` — sourced from [`ComposioHQ/awesome-claude-skills`](https://github.com/ComposioHQ/awesome-claude-skills) (Apache-2.0 / upstream `LICENSE.txt` retained in `skills.disabled/mcp-builder/LICENSE.txt`)
- `pict-test-designer` — sourced from [`omkamal/pypict-claude-skill`](https://github.com/omkamal/pypict-claude-skill) (upstream `LICENSE` retained in `skills.disabled/pict-test-designer/LICENSE`)

> Note: `jules-orchestration` (superseded by A2A) and `animate` have been removed. Skills covered by [`obra/superpowers`](https://github.com/obra/superpowers) (MIT; `tdd-bdd`, `bug-fix`, `verify`, `git-pr-workflow`, `suite-plan`, `investigate`, `deep-review`) were pruned to avoid duplication. Where an official Marketplace plugin exists from an upstream provider, prefer installing it from the Marketplace for automatic updates.

## Workflow & Guardrail Inspiration

Selected workflow patterns, lifecycle guardrail concepts (PreToolUse command safety, Stop diff/ADR gate with 2x loop-breaker, PostInvocation compaction watch, ephemeral workspace state, 3-lens blind/acceptance review architecture, and live swarm Mission Control board/graph concepts) were adapted in Python/ESM from **[`magalz/ignis-swarm`](https://github.com/magalz/ignis-swarm)** (MIT License © 2026 magalz).

Autonomous `/autopilot` & `/quota-burn` loop patterns (circuit breaker, stagnation detection, dual-condition exit gates, and PR/CI remediation loop) were inspired by **[`frankbria/ralph-claude-code`](https://github.com/frankbria/ralph-claude-code)** (MIT License), **[`AnandChowdhary/continuous-claude`](https://github.com/AnandChowdhary/continuous-claude)** (MIT License), and **[`oranmcclintock/quotanap`](https://github.com/oranmcclintock/quotanap)** (MIT License). Lightweight static security-guidance and silent-failure / comment-drift review criteria were inspired by **[`anthropics/claude-plugins-official`](https://github.com/anthropics/claude-plugins-official)** (`security-guidance`, `pr-review-toolkit`, MIT/Apache-2.0).

Live activity mascot architecture (flicker-free hashed SVG wallpaper swapping with invisible `chat` preload and owner lease, 25 tool-activity animation concepts, perch positions, and tool-to-action mapping) was inspired by **[`SaadBelal/busy-agy`](https://github.com/SaadBelal/busy-agy)** (MIT License © 2027 Saad).

All other code, rules, themes, MCP server, UI, and documentation are © FaserF (MIT).

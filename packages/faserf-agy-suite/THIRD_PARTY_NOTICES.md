# Third-Party Notices (`faserf-agy-suite`)

This plugin bundles selected optional (opt-in, disabled by default) third-party skills under `skills.disabled/`. Each bundled skill retains its original upstream `LICENSE` file in its directory:

- `apple-design` — upstream license retained in `skills.disabled/apple-design/LICENSE`
- `design-taste-frontend` — upstream license retained in `skills.disabled/design-taste-frontend/LICENSE`
- `emil-design-eng` — upstream license retained in `skills.disabled/emil-design-eng/LICENSE`
- `fix-layout-shift` — upstream license retained in `skills.disabled/fix-layout-shift/LICENSE`
- `frontend-design` — upstream license retained in `skills.disabled/frontend-design/LICENSE.txt`
- `impeccable` — upstream license & notices retained in `skills.disabled/impeccable/LICENSE` and `NOTICE.md`
- `reverse-engineer-anything` — optional reverse-engineering skill (no official Antigravity Marketplace plugin available; check upstream provider for updates)

> Note: `jules-orchestration` (superseded by A2A) and `animate` have been removed. Where an official Marketplace plugin exists from an upstream provider, prefer installing it from the Marketplace for automatic updates.

### Workflow & Guardrail Inspiration

Selected workflow patterns, lifecycle guardrail concepts (PreToolUse command safety, Stop diff/ADR gate with 2x loop-breaker, PostInvocation compaction watch, ephemeral workspace state, 3-lens blind/acceptance review architecture, and live swarm Mission Control board/graph concepts) were adapted in Python/ESM from **[`magalz/ignis-swarm`](https://github.com/magalz/ignis-swarm)** (MIT License © 2026 magalz).

All other code, rules, themes, MCP server, UI, and documentation are © FaserF (MIT).

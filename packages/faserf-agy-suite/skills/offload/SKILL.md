---
name: offload
description: Master token-efficient routing hub for OmniRoute, Paseo, OpenCode, AGX/Gemini Web, Fleet/A2A, and Hermes ACP. Use before heavy research, bulk text processing, or async coding delegation.
---

# Unified Offload Router

Pick the single cheapest runtime that preserves full quality:

1. **Weak-AI text / triage / bulk logs** → read `skills/omniroute/SKILL.md` and run `scripts/offload_cli.py omniroute ...`.
2. **Async multi-file coding / PRs** → read `skills/paseo/SKILL.md` and run `scripts/offload_cli.py paseo|opencode ...`.
3. **Deep research / architecture / second-opinion review** → spawn `flash_lite` subagent (`gemini-web` or `offload-router`) calling `agx_task_start` + `agx_task_status`.
4. **Fleet status / A2A / Hermes ACP handoff** → read `skills/fleet/SKILL.md` and run `scripts/offload_cli.py fleet ...`.
5. **Quick edits, shell checks, <150-word Q&A** → execute directly locally.

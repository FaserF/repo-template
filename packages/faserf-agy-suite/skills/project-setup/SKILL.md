---
name: project-setup
description: Detect repository stack, create a lean project brief (.agents/rules/project-brief.md or local .faserf-swarm/project-brief.md), record SHA-256 freshness fingerprint, and manage local .faserf-swarm/backlog.json.
---

# `/project-setup` — Stack Detection, Lean Brief & Local Backlog

Configure deterministic per-project context without bloating `AGENTS.md` or committing machine-local state.

## CLI & MCP Commands

```bash
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" project status --cwd .
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" project init --cwd . --brief-mode committed
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" project mark-fresh --cwd .
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" project backlog-add "Follow-up task" --priority P2
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" project backlog-list
python3 "${PLUGIN_ROOT}/scripts/suite_cli.py" project backlog-done BL-001
```

MCP equivalents: `suite_project_status`, `suite_project_init`, `suite_project_mark_fresh`, `suite_backlog_manage`.

## Guidelines

- **Lean Brief Only:** Document only facts an agent cannot cheaply discover (purpose, non-obvious commands, fragile areas, unwritten conventions, delivery rules). Never dump auto-generated codebase summaries or secrets.
- **Self-Ignored State:** `.faserf-swarm/` contains `.gitignore` (`*`). If git tracks any file under `.faserf-swarm/`, project state is automatically refused for safety.
- **Deterministic Freshness:** `SessionStart` compares stored SHA-256 hashes of manifests/lockfiles/CI workflows and reports only the stale file count. Refresh the brief when needed and run `project mark-fresh` at slice closure.

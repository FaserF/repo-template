---
name: consolidate-memory
description: Reflective maintenance pass over vector-memory (pgvector), project brief freshness, and .faserf-swarm/backlog.json to merge duplicates, expire stale notes, and keep pinned guardrails crisp.
---

# Memory & Backlog Consolidation (`/consolidate-memory`)

Run periodically after major milestones so future sessions orient fast with minimal tokens and zero stale context.

## Steps

1. **Inspect local project & backlog state:**

   ```bash
   python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py project status --cwd .
   python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py project backlog-list --cwd .
   ```

   - Close completed items (`project backlog-done <id>`), merge duplicates, and refresh the project brief if `stale_count > 0` (`project mark-fresh`).
2. **Audit vector memory entries (when pgvector is configured):**
   - Query recurring topics via `agy-vector-query "<topic>"`.
   - Identify duplicate lessons, outdated facts past `[expires_at:YYYY-MM-DD]`, or overly verbose entries.
   - Keep durable negative guardrails tagged `[pinned]` and concise (`<= 3` lines each).
3. **Archive finished workspace slices:**
   - Check `suite_cli.py workspace status --cwd .`; archive stale or completed slices (`workspace archive --cwd . --reason completed`).
4. **Privacy check:**
   - Verify no secrets, tokens, private domains, or raw personal paths were persisted in shared briefs or vector memory.

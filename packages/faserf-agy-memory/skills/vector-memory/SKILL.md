---
name: vector-memory
description: Search prior Antigravity chat solutions, architectural plans, walkthroughs, and learned lessons in PostgreSQL pgvector, or pin a durable lesson for future sessions.
---

# Vector Memory (`faserf-agy-memory`)

Use this skill to answer questions faster, avoid re-reading already-solved codebases, and save tokens across sessions.

## Commands

### Deep Hybrid Search

```bash
agy-vector-query "<question or error message>" --limit 6
agy-vector-query "<topic>" --source agy_lesson --limit 5
agy-vector-query "<topic>" --source agy_artifact --limit 5
```

### Pin a Durable Lesson

Only save reusable facts, bug->fix patterns, or architectural decisions (never secrets or raw tokens):

```bash
agy-vector-remember "<concise lesson learned>" --title "<short title>"
```

### Sync & Status (Opt-In)

```bash
agy-vector-sync --status
agy-vector-sync --backfill --dry-run
```

## Runtime Environment Variables

All endpoints are configured externally (never hardcode private hosts in repositories):

- `AGY_VECTOR_QUERY_ENABLED` (`true` / `false`, default `true` when DB env is set)
- `AGY_VECTOR_SYNC_ENABLED` (`true` / `false`, strict opt-in default `false`)
- `AGY_VECTOR_LEARN_LESSONS` (`true` / `false`, default `true`)
- `AGY_VECTOR_PG_DSN` or `PGHOST` / `PGPORT` / `PGUSER` / `PGPASSWORD` / `PGDATABASE`
- `AGY_VECTOR_EMBED_URL` (OpenAI-compatible `/v1/embeddings` endpoint returning 384-d vectors)
- `OMNIROUTE_URL` + `OMNIROUTE_API_KEY` (optional light LLM for lesson distillation)

# `faserf-scrum-core`

Shared zero-dependency Python package providing persistent Scrum/Kanban storage (SQLite WAL & MariaDB), canonical 5-axis labels, Jira-style repo-prefixed internal issue keys (`CEV-42`, `SEN-7`, `TPL-3`), monotonic release-channel promotion (`dev` -> `beta` -> `rc` -> `stable`), sanitized deep links, and a thin HTTP client for Cevlon Hub.

## Modules

- `schema.py` — Unified SQLite/MariaDB schema, idempotent column migrations, and `DBCursorWrapper`.
- `store.py` — Thread-safe `UnifiedScrumStore` with atomic key allocation (`BEGIN IMMEDIATE` / `FOR UPDATE`), relation batching, and SQL `q` search.
- `store_ops.py` — Internal issue dedup/reporting, commit sync, monotonic release promotion, and proposal approval transitions.
- `keys.py` — Repo slug normalization, deterministic prefix fallback, multi-key ref extraction, and public-text stripping.
- `labels.py` — Canonical 5-axis taxonomy (`type`, `priority`, `status`, `fixed`, `area`) with mutual-exclusion enforcement.
- `version_map.py` — SemVer channel classification (incl. build metadata) and transition/comment builders.
- `deep_links.py` — Sanitized bidirectional URL builders across Cevlon Hub, AGY Headless, HA Sentinel, and GitHub.
- `client.py` — `ScrumHttpClient` with scheme validation, redirect blocking, response size cap, and structured error envelopes.

## Testing

```bash
PYTEST_DISABLE_PLUGIN_AUTOLOAD=1 pytest packages/faserf-scrum-core/tests -q
ruff check packages/faserf-scrum-core/src packages/faserf-scrum-core/tests
```

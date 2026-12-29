# faserf-search-core

Centralized Python runtime for FaserF Universal Search:

- Contract constants matching `contracts/universal-search-v1.json`
- PG18 `pgvector` habit & semantic recall store with atomic JSON fallback
- Exact-query shortcut learning (`eq`), negative skip demotion (`sk`), and weekday/weekend buckets (`dw`)
- Home Assistant-style `SearchPluginRegistry` discovering `facets: [search_provider]` plugins
- Reusable `aiohttp` route factory (`POST /api/v1/search/signals`, `GET /api/v1/search/profile`, `GET /api/v1/search/semantic`)

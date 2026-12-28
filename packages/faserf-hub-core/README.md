# faserf-hub-core

Shared hub runtime primitives for `@FaserF` Hub deployments:

- `action_receipts`: HMAC-SHA256 signed action receipt ledger with JSONL persistence and rollback status tracking.
- `automation_graph`: Safe XML parser (DTD/ENTITY guard + optional `defusedxml`), visual node-graph normalizer, and BFS execution planner.
- `voice_talker_core`: Fast Talker vs. background Reasoner classifier (`HEAVY_WORK_RE` + length heuristics) and markdown-to-speech sanitizer.
- `notify_failover_core`: SQLite-backed retry outbox and TTL deduplication cache for failover notifications.

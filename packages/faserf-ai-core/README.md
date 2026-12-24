# faserf-ai-core

Shared, dependency-light Python primitives for FaserF AI services, Telegram bots, Home Assistant integrations, and Hub chat workspaces.

## Modules

- `faserf_ai_core.topics` — 10 canonical topic slugs (`infra`, `code`, `smarthome`, `comms`, `qa`, `finance`, `devices`, `commute`, `janitor`, `assistant`) and env/YAML `load_topic_thread_map()`.
- `faserf_ai_core.vector` — `TieredOnnxEmbedder` (HTTP ONNX → local Int8 ONNX → deterministic 384d lexical hash), `HybridPgVectorStore` + `reciprocal_rank_fusion`, `SemanticCoalescer`, and `RetentionPolicy`.
- `faserf_ai_core.telegram` — Du-Form Telegram HTML renderer (`<blockquote expandable>`), Bot API 9.x inline keyboards (`copy_text`, default feedback row, message effects, reactions), `DraftStreamBudgeter`, and hash-guarded `auto_pins`.
- `faserf_ai_core.chat` — Canonical `/api/v1/chats/threads` DTOs & SSE events, `ActionRegistry` (RBAC + HMAC/TTL confirm tokens + LLM/Bot API 9.x exports), and offline bilingual `LocalIntentRouter`.

## Privacy & Configuration

No private domains, internal IPs, chat IDs, or Telegram thread IDs are hardcoded. Provide numeric topic mappings via `HERMES_TOPIC_IDS_JSON` or a YAML config file, and optional embedding endpoints via `ONNX_EMBED_URL`.

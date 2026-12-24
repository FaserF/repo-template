# Vector-First Memory Rule (`faserf-agy-memory`)

- **Consume Injected Context First:** When a `<VECTOR_MEMORY_CONTEXT>` block is injected at the start of a new topic, use its file paths, prior solutions, and learned lessons before performing broad file discovery or re-reading unchanged files.
- **Query Before Blind Exploration:** When starting a complex, unfamiliar, or multi-file investigation without a high-confidence injected match, run `agy-vector-query "<concise topic>"` (or invoke the `vector-memory` skill) before reading more than 3 files.
- **Never Leak Secrets:** Do not store credentials, API keys, private tokens, or personal hostnames inside explicit `agy-vector-remember` lessons.

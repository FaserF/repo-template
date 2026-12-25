# External API Resilience, Caching & Ban-Protection Standard

All `@FaserF` repositories calling GitHub or external REST APIs should reuse
`faserf-update-core` (`http_client.py`, `http_cache.py`, `rate_limit.py`, `gh_cli.py`) rather than rolling ad-hoc HTTP loops.

## Mandatory Request Headers

Every outbound HTTP request must include:

- `User-Agent` — explicit identifying string (`<AppName>/<Version> (+https://github.com/FaserF/<repo>)`); empty/generic UAs are forbidden.
- `Accept` — explicit media type (e.g. `application/json`, `application/vnd.github+json`).
- `Accept-Encoding: gzip, deflate` — reduces bandwidth and latency.
- `If-None-Match` / `If-Modified-Since` — sent automatically by `ResilientApiClient` when cached `ETag` or `Last-Modified` exists.

## Caching & Zero-Cost Revalidation

- Use `ConditionalHttpCache` (SQLite, thread-safe, TTL + `ETag` + `Last-Modified`).
- On `HTTP 304 Not Modified`, extend freshness via `cache.touch()` and serve the cached body (**0 rate-limit cost** on GitHub and most REST APIs).
- Coalesce concurrent identical `GET`/`HEAD` requests in-flight to prevent thundering herds.

## Rate-Limit Pacing & Ban Protection

- `RateLimitGuard` parses `X-RateLimit-Limit`, `X-RateLimit-Remaining`, `X-RateLimit-Used`, `X-RateLimit-Reset`, and `Retry-After` (seconds or HTTP-date).
- Maintain a safety reserve (`reserve_remaining=10`) so interactive/CI calls never hard-exhaust quota.
- On `HTTP 429` or rate-limit `HTTP 403`: back off using `Retry-After` / `X-RateLimit-Reset` (fallback: jittered exponential backoff capped at `max_backoff_s`).
- After `circuit_threshold=3` consecutive limit hits, open the per-host circuit breaker and serve stale cached responses instead of hammering the upstream API.

## Security & Secret Hygiene

- Never log `Authorization`, `Cookie`, `X-Api-Key`, or raw tokens.
- Keep `cache_scope` bound to non-secret account/role identifiers when caching authenticated responses so users never share private payloads.

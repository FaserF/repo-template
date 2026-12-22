# Unified Fleet Logging & Error Capture

Single canonical logging contract for all `@FaserF` repositories (Home Assistant integrations, HA add-ons/apps, and web frontends). Machine-readable spec: [`shared/logging/log-spec.json`](../shared/logging/log-spec.json).

---

## 1. Core Guarantees

- **Zero silent errors:** Global hooks capture uncaught Python exceptions (`sys.excepthook`, `threading.excepthook`, `asyncio`), aiohttp HTTP 5xx/exceptions, React `ErrorBoundary` crashes, `window.onerror`, and `unhandledrejection`.
- **Frontend → HA Log Bridge:** Frontends batch and forward redacted warnings/errors to backend ingestion endpoints so they appear directly in Home Assistant / Supervisor logs.
- **Canonical Secret Redaction:** Reuses [`shared/issue-reporter/redactor-rules.json`](../shared/issue-reporter/redactor-rules.json) before buffering, emitting, or exporting diagnostics.
- **Config-Driven Verbosity:** Honors HA integration options (`log_level`, `enable_frontend_log_forwarding`) and add-on options (`/data/options.json` → `log_level`, `log_format`, `debug`, with `LOG_LEVEL` / `LOG_FORMAT` env fallback).
- **AI-Ready Structure:** In-memory ring buffers (`250` entries) and JSONL export (`FE`/`BE` origin + `trace_id` + `error_type`) allow autonomous AI diagnosis and verification.

---

## 2. Home Assistant Integrations (`faserf-ha-templates`)

Module: `faserf_ha_templates.logging_base` (mirrored at `templates/ha-integration/logging_base.py`).

```python
from faserf_ha_templates.logging_base import (
    apply_log_level_from_entry,
    register_frontend_log_endpoint,
    setup_integration_logging,
)

logger, log_buffer, redactor = setup_integration_logging(DOMAIN, entry)
register_frontend_log_endpoint(hass, DOMAIN, buffer=log_buffer, redactor=redactor)

# Live level reload in options update listener:
apply_log_level_from_entry(logger, entry)
```

- `POST /api/{domain}/logs/client` (`requires_auth=True`, rate-limited, payload-capped) → logs to `custom_components.<domain>.frontend`.
- `GET /api/{domain}/logs` (admin-only) → returns structured ring buffer entries.
- Pass `log_buffer=log_buffer` to `build_redacted_diagnostics(...)` in `diagnostics.py` to include recent redacted logs in diagnostic downloads.

---

## 3. HA Add-ons & Apps (`faserf-addon-sdk`)

Module: `faserf_addon_sdk.logging_utils`.

```python
from faserf_addon_sdk import (
    create_aiohttp_log_middleware,
    install_asyncio_exception_handler,
    make_log_routes,
    setup_addon_logging,
)

logger, log_buffer, log_cfg = setup_addon_logging("my-addon")
install_asyncio_exception_handler(loop, logger)
app.middlewares.append(create_aiohttp_log_middleware(logger))
for method, path, handler in make_log_routes(logger, log_buffer):
    app.router.add_route(method, path, handler)
```

Config precedence: `/data/options.json` (`debug: true` overrides to `debug`) → `LOG_LEVEL` / `LOG_FORMAT` env vars → defaults (`info`, `ha`).

---

## 4. Frontends (`@faserf/ui-core`, `@faserf/addon-ui`, `@faserf/ha-ui`)

```ts
import { createFaserfLogger, installGlobalErrorHandlers } from "@faserf/ui-core";

export const logger = createFaserfLogger({
  source: "my-ui",
  level: "info",
  forwardLevel: "warning",
  endpoint: "/api/logs/client", // or `/api/${domain}/logs/client`
});
installGlobalErrorHandlers(logger, { interceptFetch: true });
```

- Pass `logger={logger}` to `<ErrorBoundary name="Main" logger={logger}>` in React apps.
- Render backend + frontend entries together in `<LogViewer>` or `renderLogViewer(...)` with `FE`/`BE` badges, `trace_id`, origin filter, and one-click `JSONL` export.

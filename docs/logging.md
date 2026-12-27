---
title: Unified Fleet Logging & Error Capture
sidebar:
  label: Unified Logging
---

Canonical logging contract for all `@FaserF` Home Assistant integrations, add-ons/apps, and web frontends. Machine-readable spec: [`shared/logging/log-spec.json`](../shared/logging/log-spec.json).

## 1. Core Guarantees

- **Zero silent errors**: Global hooks capture uncaught Python exceptions (`sys.excepthook`, `threading.excepthook`, `asyncio`), aiohttp HTTP 5xx/exceptions, React `ErrorBoundary` crashes, `window.onerror`, and `unhandledrejection`.
- **Frontend → Backend bridge**: Frontends batch (`2000ms` interval, max `20` events) and forward redacted warnings/errors to backend ingestion endpoints so they land directly in Home Assistant / Supervisor logs.
- **Canonical secret redaction**: Reuses [`shared/issue-reporter/redactor-rules.json`](../shared/issue-reporter/redactor-rules.json) before buffering, emitting, or exporting diagnostics.
- **Bounded, rate-limited ingestion**: Ring buffer `250` entries (`100` max in diagnostics export), payload cap `32768` bytes, message cap `4000` chars, stack cap `8000` chars, rate limit `30` events per `60s`.
- **Structured schema**: Required fields `ts`, `level`, `origin` (`backend` | `frontend`), `source`, `message`; optional `error_type`, `traceback`, `stack`, `trace_id`, `component`, `version`, `context`.
- **Supported levels & formats**: Levels `debug`, `info` (default), `warning` (default forward), `error`, `critical`, `silent`. Formats `ha` (default), `json`, `text`.

> [!NOTE]
> See [Fleet & AI Governance](FLEET_AND_AI_GOVERNANCE.md) for how AI diagnostics and verification pipelines consume JSONL exports (`FE`/`BE` origin + `trace_id`).

## 2. Home Assistant Integrations (`faserf-ha-templates`)

Module: `faserf_ha_templates.logging_base` (see [Python & Go SDKs](PYTHON_AND_GO_SDKS.md)).

```python
from faserf_ha_templates.logging_base import (
    apply_log_level_from_entry,
    register_frontend_log_endpoint,
    setup_integration_logging,
)

logger, log_buffer, redactor = setup_integration_logging(DOMAIN, entry)
register_frontend_log_endpoint(hass, DOMAIN, buffer=log_buffer, redactor=redactor)

# Live level reload inside options update listener:
apply_log_level_from_entry(logger, entry)
```

- `POST /api/{domain}/logs/client` (`requires_auth=True`, rate-limited, payload-capped) → logs to `custom_components.<domain>.frontend`.
- `GET /api/{domain}/logs` (admin-only) → returns structured ring buffer entries.
- Config keys: `log_level`, `enable_frontend_log_forwarding`.
- Pass `log_buffer=log_buffer` to `build_redacted_diagnostics(...)` in `diagnostics.py` to include recent redacted logs in diagnostic downloads.

## 3. HA Add-ons & Apps (`faserf-addon-sdk`)

Modules: `faserf_addon_sdk.logging_utils` and `faserf_addon_sdk.logging_routes`.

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

- Endpoints: `POST /api/logs/client` and `GET /api/logs`.
- Config precedence: `/data/options.json` (`log_level`, `log_format`, `debug: true` overrides to `debug`) → `LOG_LEVEL` / `LOG_FORMAT` env vars → defaults (`info`, `ha`).

### 3b. Shell Entrypoints & Non-Python HA Add-ons (`shared/logging/faserf-log.sh`)

- Canonical shell library: [`shared/logging/faserf-log.sh`](../shared/logging/faserf-log.sh) (synced into `hassio-addons/.scripts/shared/faserf-log.sh`).
- Bridges automatically to `bashio::log.*` on Home Assistant base/s6 images and emits ISO-8601 structured `ha`/`json`/`text` lines with secret redaction and 5 MiB file rotation on minimal Debian images (e.g., `cevlon`).
- Centralizes `faserf_map_log_level <target> [level]` (`nginx`, `apache`, `python`, `node`, `go`, `mpv`, `wlroots`) and `faserf_select_seat_backend`.
- CI/verification gate: `python3 scripts/verify_addon_logging.py /path/to/hassio-addons`.

## 4. Frontends (`@faserf/ui-core`, `@faserf/addon-ui`, `@faserf/ha-ui` `v10.0.0`)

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

- Wrap React 19 UIs in `<ErrorBoundary name="Main" logger={logger}>`.
- Display combined `FE` and `BE` entries using `<LogViewer>` or `renderLogViewer(...)` with `trace_id`, origin filtering, and one-click `JSONL` export. See [Frontend UI Kits](FRONTEND_UI.md).

> [!IMPORTANT]
> Never swallow exceptions (`except: pass`) or re-raise with `raise e`. Always use `raise ... from e` or a bare `raise`, and log recovered failures at `warning` or `debug` level.

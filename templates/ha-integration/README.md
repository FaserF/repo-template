# Home Assistant Integration Templates (`FaserF/repo-template`)

The reusable Python library modules that previously lived in this directory have been
consolidated into the canonical **`faserf-ha-templates`** package
([`packages/faserf-ha-templates/`](../../packages/faserf-ha-templates/)) and
**`faserf-update-core`** ([`packages/faserf-update-core/`](../../packages/faserf-update-core/))
to eliminate duplicate copies and drift.

Import directly from the canonical packages:

- `faserf_ha_templates.addon_client_base`: Zero-dependency `aiohttp` client base with retry, backoff, rate-limit handling, and auth headers.
- `faserf_ha_templates.config_flow_base` (`config_flow_helpers`, `config_flow_introspection`, `config_flow_privacy`, `config_flow_progress`, `config_flow_selectors`): Supervisor + candidate-host probe + options flow helpers.
- `faserf_ha_templates.coordinator_base`: Exponential-backoff `DataUpdateCoordinator` + HA `2026.12+` compatible repair issue creation, startup 503 grace, and diagnostics backup snapshot.
- `faserf_ha_templates.diagnostics_base`: Redacted diagnostics helper with `ISSUE_KEYS_TO_REDACT` and optional ring-buffer log export.
- `faserf_ha_templates.entity_base`: `DeviceInfo` builder with panel deep-link / Starlight docs fallback and attribute hygiene helpers.
- `faserf_ha_templates.github_api_base`, `github_client_base`, `github_client_cache`: GitHub auth status and ETag-cached Releases clients.
- `faserf_ha_templates.google_auth_base`: Hex key normalization and atomic secret JSON writer.
- `faserf_ha_templates.ha_sentinel_discovery`: HA Sentinel proxy discovery helpers.
- `faserf_ha_templates.logging_base`: Structured HA logging and secret redaction.
- `faserf_ha_templates.update_base`: Centralized `UpdateEntity` helpers backed by `faserf_update_core`.
- `faserf_update_core.mcp_core`: Shared zero-dependency MCP Streamable HTTP JSON-RPC 2.0 core.

For HACS-compatible (`requirements: []`) integrations, vendor the required module from
`packages/faserf-ha-templates/src/faserf_ha_templates/` during release packaging rather
than maintaining a duplicate copy under `templates/ha-integration/`.

Blueprints remain under [`blueprints/`](blueprints/).

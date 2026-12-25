# Home Assistant Add-on Templates (`FaserF/repo-template`)

The reusable Python library modules that previously lived in this directory have been
consolidated into the canonical **`faserf-addon-sdk`** package
([`packages/faserf-addon-sdk/`](../../packages/faserf-addon-sdk/)) and
**`faserf-update-core`** ([`packages/faserf-update-core/`](../../packages/faserf-update-core/))
to eliminate duplicate copies and drift.

Import directly from the canonical packages:

- `faserf_addon_sdk.addon_auth` & `addon_auth_tokens`: Standardized OIDC SSO, local break-glass password, HMAC-signed session cookie, and HA Ingress supervisor/loopback peer-trust authentication core.
- `faserf_addon_sdk.addon_oidc`: `SupervisorOidcAutoConfigurator` plus multi-provider PKCE S256 client (`MultiProviderOidcClient`, `OidcProviderSpec`, `resolve_request_origin`, `validate_authorize_url`).
- `faserf_addon_sdk.ha_addon_discovery`: Supervisor companion discovery and MCP config builder.
- `faserf_addon_sdk.mqtt_discovery`: MQTT Auto-Discovery and mutual service announcement helpers.
- `faserf_addon_sdk.terminal_bridge`: Companion terminal discovery bridge (`paseo`, `ssh`, `vscode`).
- `faserf_update_core.mcp_core`: Shared zero-dependency MCP Streamable HTTP JSON-RPC 2.0 core.

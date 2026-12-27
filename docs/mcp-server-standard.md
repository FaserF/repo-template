---
title: Standardized Opt-In MCP Server Architecture
sidebar:
  label: MCP Server Standard
---

All FaserF Home Assistant add-ons (`faserf-addon-sdk`) and custom integrations (`faserf-ha-templates`) share a zero-dependency pure-Python **MCP Streamable HTTP** core implementing JSON-RPC 2.0 and MCP specification **`2025-03-26`**.

## Design Principles

- **Opt-In by Default**: Every endpoint ships with `mcp_enabled: false`. Disabled endpoints return HTTP `404`.
- **Constant-Time Token Auth**: Protected by a dedicated `mcp_api_token` verified with `hmac.compare_digest` via `Authorization: Bearer <token>` or `?token=<token>`. Missing or invalid tokens return HTTP `401` with `WWW-Authenticate: Bearer realm="mcp"`.
- **Optional Read-Only Guardrail**: Setting `mcp_read_only: true` hides mutating tools (`read_only=False`) from `tools/list` and rejects direct calls with `isError: true` (`read_only_mode`).
- **Stateless Streamable HTTP**:
  - `POST` handles single and batch JSON-RPC 2.0 requests (`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`). Notifications return HTTP `202 Accepted`.
  - `GET` returns `405 Method Not Allowed` (`Allow: POST, DELETE`).
  - `DELETE` returns `204 No Content`.
- **Zero Runtime Dependencies**: Both `mcp_core.py` modules use only the Python **3.14+** standard library; `fastapi`, `aiohttp`, `homeassistant`, and `voluptuous` are imported lazily.

## Endpoints & Packages

| Component | Package / Module | Endpoint |
| :--- | :--- | :--- |
| Home Assistant Add-ons | `faserf-addon-sdk` (`mcp_core.py`, `mcp_server.py`) | `/api/mcp` |
| Home Assistant Integrations | `faserf-ha-templates` (`mcp_core.py`, `mcp_server_base.py`) | `/api/<domain>/mcp` |

> [!NOTE]
> See [Python & Go SDKs](PYTHON_AND_GO_SDKS.md) for installation, versioning, and companion modules (`a2a_core.py`, `addon_auth.py`, `a2a_router_base.py`).

## Add-on Usage (`faserf-addon-sdk`)

```python
from faserf_addon_sdk import (
    McpServerConfig,
    McpServerCore,
    build_fastapi_mcp_router,
    ensure_mcp_token,
)

core = McpServerCore("my-addon", "1.0.0")


@core.tool("my_status", "Return current runtime status.", read_only=True)
async def _status(_args: dict) -> dict:
    return {"ok": True}


app.include_router(
    build_fastapi_mcp_router(
        core,
        lambda: McpServerConfig(
            enabled=options.get("mcp_enabled", False),
            api_token=ensure_mcp_token(data_dir, options.get("mcp_api_token", "")),
            read_only=options.get("mcp_read_only", False),
        ),
    )
)
```

## Integration Usage (`faserf-ha-templates`)

```python
from faserf_ha_templates.mcp_core import McpServerCore
from faserf_ha_templates.mcp_server_base import (
    HaMcpConfig,
    async_register_ha_mcp_view,
    build_mcp_options_schema,
    ensure_ha_mcp_token,
)
```

## Gateway Registration & Security

- Register enabled endpoints as `type: "streamable-http"` with concise tool descriptions and semantic tags so smart routing discovers tools without duplicating overlapping servers.
- **Mandatory local vendoring:** Any HA integration shipping `mcp_server.py` must vendor canonical `mcp_core.py` and `mcp_server_base.py` via `python3 scripts/ha_mcp_vendor_sync.py --sync <repo>` and use relative fallback imports (`from .mcp_core` / `from .mcp_server_base`) rather than silently disabling MCP (`async_register_ha_mcp_view = None`). Enforced by `scripts/check_ha_integration.py`.
- **Actionable gateway errors:** Domain-scoped proxies guarding `tools/call` must return MCP tool error payloads (`{"result": {"isError": true, "content": [{"type": "text", "text": "..."}]}}`) instead of bare JSON-RPC protocol errors so clients like Claude and Gemini display the exact reason and target domain hint instead of generic empty-result messages.
- Keep `mcp_read_only: true` for monitoring-only deployments.
- Never commit or log `mcp_api_token`; redaction rules in [`shared/issue-reporter/redactor-rules.json`](../shared/issue-reporter/redactor-rules.json) strip bearer tokens and API keys automatically (see [Unified Logging](logging.md)).

> [!IMPORTANT]
> Tools that mutate external state or trigger physical/privacy-sensitive actions must declare `read_only=False` so read-only mode blocks them automatically.

# Standardized Opt-In MCP Server Architecture

All FaserF Home Assistant add-ons (`faserf-addon-sdk`) and custom integrations (`faserf-ha-templates`) share a zero-dependency pure-Python **MCP Streamable HTTP** core (JSON-RPC 2.0, MCP specification `2025-03-26`).

## Design Principles

- **Opt-In by Default**: Every MCP endpoint ships with `mcp_enabled: false`. When disabled, all requests return HTTP `404`.
- **Dedicated Token Authentication**: Protected by a dedicated `mcp_api_token` verified with `hmac.compare_digest` via either `Authorization: Bearer <token>` or `?token=<token>` query parameter. Missing or invalid tokens return HTTP `401` with `WWW-Authenticate: Bearer realm="mcp"`.
- **Optional Read-Only Guardrail**: Setting `mcp_read_only: true` automatically hides mutating tools (`read_only=False`) from `tools/list` and rejects calls with `isError: true` (`read_only_mode`).
- **Stateless Streamable HTTP**:
  - `POST` handles single and batch JSON-RPC 2.0 requests (`initialize`, `notifications/initialized`, `ping`, `tools/list`, `tools/call`). Notifications return HTTP `202 Accepted`.
  - `GET` returns `405 Method Not Allowed` (`Allow: POST, DELETE`).
  - `DELETE` returns `204 No Content`.
- **Zero Runtime Dependencies**: Core uses only the Python standard library; `fastapi` / `aiohttp` / `homeassistant` / `voluptuous` are imported lazily.

## Endpoints

| Component | Package | Endpoint |
| :--- | :--- | :--- |
| Home Assistant Add-ons | `faserf-addon-sdk` | `/api/mcp` |
| Home Assistant Integrations | `faserf-ha-templates` | `/api/<domain>/mcp` |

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

## MCPHub `$smart` Integration

Register each enabled endpoint in MCPHub as `type: "streamable-http"` with concise descriptions and semantic tags so `$smart` routing discovers tools accurately without duplicating overlapping endpoints.

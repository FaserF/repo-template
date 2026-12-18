# Home Assistant Integration Templates (`FaserF/repo-template`)

Self-contained reference modules for HACS-compatible (`requirements: []`) integrations paired with `FaserF/hassio-addons`:

- `addon_client_base.py`: Zero-dependency `aiohttp` client base with retry, backoff, rate-limit handling, and auth headers.
- `config_flow_base.py`: Supervisor + candidate-host probe + local `.api_token` reader helpers.
- `coordinator_base.py`: Exponential-backoff `DataUpdateCoordinator` + HA `2026.12+` compatible repair issue creation.
- `diagnostics_base.py`: Redacted diagnostics helper with `ISSUE_KEYS_TO_REDACT`.
- `update_base.py`: Centralized `UpdateEntity` version comparison (`YYYY.MM.P`, `M.m.p`, `beta`, `dev`, mutable tags), clamping, and ETag-cached GitHub Releases API client.

Copy/adapt these modules directly into `custom_components/<domain>/` so the integration remains 100% standalone with zero external runtime dependencies.

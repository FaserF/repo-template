# Home Assistant Integration Templates (`FaserF/repo-template`)

Self-contained reference modules for HACS-compatible (`requirements: []`) integrations paired with `FaserF/hassio-addons`:

- `addon_client_base.py`: Zero-dependency `aiohttp` client base with retry, backoff, rate-limit handling, and auth headers.
- `config_flow_base.py`: Supervisor + candidate-host probe + local `.api_token` reader helpers.
- `coordinator_base.py`: Exponential-backoff `DataUpdateCoordinator` + HA `2026.12+` compatible repair issue creation.
- `diagnostics_base.py`: Redacted diagnostics helper with `ISSUE_KEYS_TO_REDACT`.
- `update_base.py`: Centralized `UpdateEntity` version comparison (`YYYY.MM.P`, `M.m.p`, `beta`, `dev`, mutable tags), clamping, and ETag-cached GitHub Releases API client.

Copy/adapt these modules directly into `custom_components/<domain>/` so the integration remains 100% standalone with zero external runtime dependencies.

## Centralized Test & Lint Toolchain (`v6.0.0+`)

Optional extras bundle the pinned fleet toolchain so child repositories only need a single line in `requirements_test.txt`:

- `[test]`: Full Home Assistant integration test + lint + type-check stack (`pytest-homeassistant-custom-component`, `pytest`, `pytest-asyncio`, `pytest-cov`, `pytest-socket`, `pytest-timeout`, `pytest-xdist`, `freezegun`, `syrupy`, `ruff`, `mypy`, `bandit`, `types-*`).
- `[lint]`: Lightweight lint/type-check stack without Home Assistant core (`ruff`, `mypy`, `bandit`, `types-*`).

```text
faserf-ha-templates[test] @ https://github.com/FaserF/repo-template/releases/download/v6.0.0/faserf_ha_templates-6.0.0-py3-none-any.whl
```

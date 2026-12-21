# Centralized Python toolchain config (`templates/python-config/`)

Single source of truth for the Python lint/type/test toolchain of all FaserF child repos.

| File | Synced to (child) | Consumed by |
|---|---|---|
| `ruff.toml` | `.github/faserf/ruff.toml` | child `pyproject.toml`: `[tool.ruff] extend = ".github/faserf/ruff.toml"` |
| `mypy.ini` | `.github/faserf/mypy.ini` | `reusable-ci.yml` (`mypy --config-file`), merged with optional `mypy.local.ini` |
| `pytest.toml` | copied into child `pyproject.toml` | `[tool.pytest.ini_options]` block (pytest cannot extend files) |

## Child migration

`requirements_test.txt` (HA integrations):

```text
faserf-ha-templates[test] @ https://github.com/FaserF/repo-template/releases/download/v6.0.0/faserf_ha_templates-6.0.0-py3-none-any.whl
# + repo-specific runtime/test extras (manifest.json requirements etc.)
```

`requirements_test.txt` (add-on repos): `faserf-addon-sdk[test] @ .../faserf_addon_sdk-6.0.0-py3-none-any.whl`

Redundant in children after migration: `mypy.ini`, `pytest.ini`, `[tool.mypy]`, `[tool.ruff.lint]`,
`[project.optional-dependencies].test`, and unpinned `pytest*`/`ruff`/`mypy` lines in `requirements_test.txt`.

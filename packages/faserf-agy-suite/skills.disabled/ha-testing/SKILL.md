---
name: ha-testing
description: Home Assistant integration unit and integration testing suite guidelines using pytest, pytest-homeassistant-custom-component, and mocks. Use when creating or running tests for HA components.
---

# Home Assistant Testing Guide

Guidelines for testing Home Assistant integrations with pytest.

## 1. Test Environment Setup

- Test runner: `pytest` with `pytest-asyncio` and `pytest-homeassistant-custom-component`.
- Command:

  ```bash
  pytest tests/ -v
  ```

## 2. Common Fixtures

- `hass`: The mock Home Assistant core instance.
- `aioclient_mock`: Mocking outgoing HTTP requests made via `async_get_clientsession(hass)`.
- `mock_config_entry`: Setting up test config entries.

## 3. Config Flow Test Pattern

```python
async def test_form(hass: HomeAssistant, mock_api) -> None:
    result = await hass.config_entries.flow.async_init(DOMAIN, context={"source": config_entries.SOURCE_USER})
    assert result["type"] == FlowResultType.FORM
    assert result["errors"] == {}

    result2 = await hass.config_entries.flow.async_configure(
        result["flow_id"],
        {"host": "192.168.1.1", "username": "root", "password": "password"},
    )
    await hass.async_block_till_done()
    assert result2["type"] == FlowResultType.CREATE_ENTRY
```

## 4. Coordinator & State Updates

- Mock API responses with async fixtures.
- Call `await coordinator.async_refresh()` or `async_fire_time_changed`.
- Verify entity states via `hass.states.get("sensor.<domain>_<key>")`.
- Assert both state value and attributes (`state.attributes`).

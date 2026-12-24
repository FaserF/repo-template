---
name: ha-integration
description: Home Assistant custom component integration architecture and best practices. Use when building, modifying, or reviewing Home Assistant integrations (e.g. ha-openwrt, ha-db_infoscreen).
---

# Home Assistant Integration Best Practices

Guidelines for developing robust Home Assistant custom components (`custom_components/<domain>/`).

## 1. Core Architecture

- **DataUpdateCoordinator:** Prefer `DataUpdateCoordinator` for polling APIs rather than individual entity updates.
- **Entity Descriptions:** Use typed dataclasses deriving from `EntityDescription` (e.g. `SensorEntityDescription`, `BinarySensorEntityDescription`).
- **Config Flow:**
  - Store config in `config_entries`.
  - Support re-authentication flow (`STEP_REAUTH`) and options flow (`async_step_init`) where applicable.
  - Validate user input during setup before creating the entry.

## 2. Entity Lifecycle & Unloading

- Always implement clean unloading in `async_unload_entry`:

  ```python
  async def async_unload_entry(hass: HomeAssistant, entry: ConfigEntry) -> bool:
      unload_ok = await hass.config_entries.async_unload_platforms(entry, PLATFORMS)
      if unload_ok:
          hass.data[DOMAIN].pop(entry.entry_id, None)
      return unload_ok
  ```

- Entity unique IDs must be deterministic and never change across reboots (e.g. MAC address or stable device serial + key).

## 3. Logging & Exceptions

- Subclass `HomeAssistantError` for integration-specific exceptions:
  - `CannotConnect`, `InvalidAuth`, `DeviceBusy`.
- Keep debug logging minimal in production; use `_LOGGER.debug()` for payload dumps.
- Never log passwords, tokens, or plaintext credentials.

## 4. Manifest & Versioning

- Keep `manifest.json` synchronized:
  - Proper `version` adhering to Semantic Versioning.
  - Explicit `requirements` with pinned or minimum versions.
  - Valid `codeowners` and `iot_class`.
  - **`categories`** (1–3 valid slugs from HA Core `integration_categories.json`, primary first; no parent+child duplicates; omit for `entity`/`system` types).
  - **`connectivity`** (valid slugs from HA Core `integration_connectivity.json`, e.g. `cloud`, `network`, `host`, `bluetooth`, `mqtt`; omit for `entity`/`system` types).

## 5. Home Assistant 2026.12+ Best Practices

- **Marketplace README Exclusions:** Wrap GitHub-only badges and manual/HACS installation instructions in `README.md` with:

  ```markdown
  <!-- ha-marketplace:exclude-start -->
  ...
  <!-- ha-marketplace:exclude-end -->
  ```

- **Coordinator Unreachable Errors:** Raise `UpdateFailedUnreachable` (from `homeassistant.helpers.update_coordinator`, added in 2026.12) for connection/timeout/offline errors so HA logs once at `INFO` instead of spamming `ERROR`. Keep `UpdateFailed` for unexpected/parse errors and `ConfigEntryAuthFailed` for auth failures.
- **Diagnostics Issue Redaction:** When the integration creates repair issues (`async_create_issue`), define `ISSUE_KEYS_TO_REDACT` in `diagnostics.py` (added in 2026.12) to scrub sensitive issue data/placeholders (`token`, `password`, `host`, `ip`, `mac`, `email`, `username`, etc.).
- **Auth Providers Opt-In MFA:** `support_mfa` was removed in 2026.11; custom auth providers must extend `MfaLoginFlow` to opt in to MFA.
- **Ingress Header Migration:** Apps/add-ons using HA Ingress must prefer `X-Forwarded-Prefix` (added in 2026.12) with fallback to `X-Ingress-Path` (removed in 2027.12).
- **Minimum HA Version:** Set `"homeassistant": "2026.12.0"` in `hacs.json` when using 2026.12+ APIs.

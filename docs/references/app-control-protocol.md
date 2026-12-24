---
title: App Control Protocol, Kotlin Core & CLI Reference
sidebar:
  label: Protocol & CLI
---

Reference for `de.faserf:app-control-core` (`10.1.0+`) and `faserf-ctl`.

## JSON Envelope

Every command uses a request/response JSON envelope:

```json
{ "id": "req-1", "cmd": "navigate", "args": { "route": "settings", "sub": "theme" } }
```

```json
{ "id": "req-1", "ok": true, "data": { "route": "settings", "sub": "theme" }, "error": null }
```

Error responses set `"ok": false` and populate `"error": { "code": "...", "message": "..." }` using `ControlErrorCodes` (`INVALID_REQUEST`, `UNKNOWN_COMMAND`, `INVALID_ARGS`, `NOT_FOUND`, `UNSUPPORTED`, `TIMEOUT`, `INTERNAL_ERROR`).

## Standard Dispatcher Commands

| Command | Arguments | Behavior |
| :--- | :--- | :--- |
| `ping` | — | Returns `{pong: true, timestampMs}` |
| `version` | — | Returns app & protocol version metadata |
| `manifest` | — | Returns full `ControlRegistry.manifestJson()` |
| `routes.list` | — | Lists registered `RouteSpec` entries |
| `navigate` | `{route, sub?}` | Navigates to route and optional sub-route |
| `back` | — | Pops one step from navigation stack |
| `settings.list` | — | Lists registered `SettingSpec` entries |
| `settings.get` | `{key}` | Reads current value of setting `key` |
| `settings.set` | `{key, value}` | Updates setting `key` |
| `settings.reset` | `{key?}` | Resets one setting or all settings |
| `actions.list` | — | Lists registered `ActionSpec` entries |
| `action` | `{id, args?}` | Invokes registered action `id` |
| `state` | `{scope?}` | Returns state snapshot for `scope` (default `all`) |
| `wait` | `{scope?, path, equals, timeoutMs?}` | Polls `state(scope)` until dot-path equals expected value |
| `snapshot` | `{path?}` | Captures visual/structural snapshot |
| `logs` | `{tail?, level?}` | Returns recent log entries |

## Transports (`faserf-ctl`)

- **Desktop (`--target desktop`)**: Loopback HTTP `127.0.0.1` with `Authorization: Bearer <token>`. Reads `url`/`port` and `token` from `--url`/`--token`, `FASERF_CONTROL_URL`/`FASERF_CONTROL_TOKEN`, or `%LOCALAPPDATA%\SmartHomeLauncher\control.json`.
- **Android (`--target adb`)**: Encodes request JSON as Base64 and invokes:
  `adb -s <serial> shell am broadcast -a <pkg>.CONFIG_CMD -n <pkg>/app.flick.tv.FaserfConfigReceiver --es cmd control --es json <base64-json>`.
  Parses `data="..."` from broadcast output and supports `adb pull` for large artifacts.

## YAML E2E Flow Schema

```yaml
name: settings-roundtrip
platform: common
skip_if_env_missing: []
steps:
  - navigate: { route: settings, sub: theme }
  - set: { key: theme.mode, value: "${E2E_THEME:-oled}" }
  - action: { id: accounts.sync, args: { force: true } }
  - wait: { scope: all, path: settings.theme.mode, equals: oled, timeout_ms: 5000 }
  - assert_state: { scope: all, path: settings.theme.mode, equals: oled }
  - snapshot: { name: settings-oled }
  - expect_no_crash: { tail: 200 }
  - back: {}
```

Supported step keys: `navigate`, `back`, `set`, `reset`, `action`, `wait`, `assert_state` (`equals`, `not_equals`, `contains`, `exists`), `snapshot`, `expect_no_crash`, and `skip_if_env_missing`.

## CLI Commands

```bash
faserf-ctl --target desktop ping
faserf-ctl run e2e/flows/common e2e/flows/desktop --target desktop --out .e2e-out --junit .e2e-out/junit.xml
faserf-ctl coverage --manifest control-manifest.json --flows e2e/flows --report .e2e-out/coverage.md --min-coverage 80
```

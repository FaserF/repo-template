# Python, Go & .NET SDKs

In addition to frontend and Android libraries, `FaserF/repo-template` maintains shared backend SDKs across Python, Go, and .NET, plus the unified `faserf-agy-suite` Antigravity plugin. All SDKs track the lockstep repository `VERSION` (`11.0.0`).

## Toolchain Targets

| Runtime | Fleet Standard | Package Metadata / Notes |
|---|---|---|
| **Python** | **3.14 / 3.15** (CI matrix runs 3.15 with 3.14 fallback) | `requires-python` is `>=3.11` (`faserf-addon-sdk`) or `>=3.12` (other SDKs); `faserf-ctl` requires `>=3.14` |
| **Go** | **1.25 – 1.27** | `go 1.25` directive in `go/updatecheck/go.mod` |
| **.NET** | **.NET 10.0** (`net10.0`) | `Jellyfin.Controller` & `Jellyfin.Model` `12.4.0` (`PrivateAssets="all"`) |

## Python Packages (`packages/`)

### `faserf-addon-sdk`

Standardized runtime helpers for Home Assistant add-ons and containerized apps (`packages/faserf-addon-sdk/`).

- **Auth & multi-provider OIDC**: `addon_auth.py`, `addon_auth_tokens.py`, `addon_oidc.py` (multi-provider OIDC SSO aligned with `shared/ecosystem/oidc-providers-spec.json`)
- **Discovery & health**: `ha_addon_discovery.py`, `mqtt_discovery.py` (aligned with `shared/ecosystem/mqtt-discovery-spec.json`), `hardware_probe.py`, `health_routes.py`, `heartbeat_mutex.py`
- **Agent & MCP bridges**: `a2a_core.py`, `mcp_server.py`, `terminal_bridge.py` (consuming shared MCP core from `faserf-update-core`)
- **Logging, push, backup & telemetry**: `logging_utils.py`, `logging_routes.py`, `push_routes.py`, `retry_queue.py`, `backup_hooks.py`, `telemetry_hooks.py`
- **Updates & GitHub**: `github_api.py`, `release_cache.py`, `update_routes.py`
- **Internal pin**: `dependencies = ["faserf-update-core>=11.0.0"]` and optional extras `update` & centralized `test` toolchain (`pytest`, `mypy`, `bandit`, `pyyaml`).

### `faserf-ha-templates`

Reusable base classes and utilities for Home Assistant custom integrations (`packages/faserf-ha-templates/`).

- **Core integration bases**: `coordinator_base.py`, `entity_base.py`, `diagnostics_base.py`, `repairs_base.py`, `migration_base.py`, `notify_base.py`, `update_base.py`, `self_update_base.py`
- **Config flow suite**: `config_flow_base.py`, `config_flow_helpers.py`, `config_flow_introspection.py`, `config_flow_privacy.py`, `config_flow_progress.py`, `config_flow_selectors.py`
- **Panels & standalone PWA**: `panel_base.py`, `panel_api_base.py`, `panel_loader.py`, `ws_api_base.py`, `dashboard_bundle.py`, `standalone_pwa.py`, `standalone_pwa_assets.py`, `static_files.py`, `demo_fixtures.py`
- **AI, MCP & A2A**: `a2a_router_base.py`, `agent_supervisor_base.py`, `llm_api_base.py`, `mcp_core.py`, `mcp_server_base.py`, `smart_task_router_base.py`
- **Clients & ecosystem**: `addon_client_base.py`, `addon_discovery.py`, `ecosystem.py`, `github_api_base.py`, `github_client_base.py`, `github_client_cache.py`, `google_auth_base.py`, `ha_sentinel_discovery.py`, `logging_base.py`, `opening_hours.py`, `portal_ast.py`, `scraping_base.py`
- **Internal pin**: `dependencies = ["faserf-update-core>=11.0.0"]` and optional `lint` extra (`bandit`, `mypy`, `ruff`, type stubs).

### `faserf-ai-core`

Shared AI, vector search, capability bridge, notification schema, chat protocol, and Telegram Bot API 9.x primitives (`packages/faserf-ai-core/`).

- **Top-level**: `capabilities.py` (capability bridge validated against `shared/ecosystem/capability-bridge.schema.json`), `topics.py`, `runtime_modes.py`
- **Notifications (`notify/`)**: Typed notification envelope, presence/attention schemas, `routing.py`, and `serializers.py` (matching `shared/notifications/*.schema.json`)
- **Vector (`vector/`)**: `embedder.py` (tiered 384d ONNX/lexical embeddings), `hybrid_store.py` (pgvector hybrid RRF), `coalescer.py`, `retention.py`
- **Chat (`chat/`)**: `protocol.py`, `action_registry.py` (RBAC action registry), `local_router.py` (offline intent routing)
- **Telegram (`telegram/`)**: `bot_api9.py`, `html_renderer.py`, `draft_stream.py`, `auto_pins.py`, `live_features.py`
- **Optional extras**: `http` (`aiohttp`), `onnx` (`onnxruntime`, `numpy`), `yaml` (`pyyaml`), `test`.

### `faserf-update-core`

Unified cross-platform GitHub Releases update checker, resilient HTTP client, MCP core SSoT, download verifier, and atomic swap library (`packages/faserf-update-core/`).

- **HTTP & MCP SSoT**: `http_client.py` (resilient async/sync HTTP with retry/backoff), `http_cache.py` (ETag/304 conditional requests), `rate_limit.py` (quota/backoff handling), `gh_cli.py` (high-level `gh` CLI wrapper), `mcp_core.py` (zero-dependency MCP Streamable HTTP `2025-03-26` core)
- **Version & channel**: `version.py`, `channel.py`, `models.py`
- **Fetching & fallbacks**: `source.py`, `github_api.py`, `atom.py`, `changelog.py`, `cache.py`, `transport.py`
- **Asset install**: `assets.py`, `download.py`, `install_fs.py`, `desktop.py`
- **Optional extras**: `aiohttp`, `httpx`, `test`.

### `faserf-ctl`

Unified app control CLI, Desktop HTTP / Android ADB transports, YAML E2E flow runner, JUnit XML reporter, and manifest coverage checker (`packages/faserf-ctl/`, Python `>=3.14`). See [App Control & E2E](app-control.md).

### `faserf-agy-suite` (Unified Antigravity Plugin)

Single source of truth plugin (`packages/faserf-agy-suite/`, plugin version `1.4.2`) replacing all legacy standalone plugins (`faserf-agy-theme`, `faserf-agy-offload`, `faserf-agy-memory`, `agy-fleet`).

- Ships MCP App Settings UI (`ui/settings.html`), `/fswarm`, `/swarm-review`, Vector Memory, Fleet/A2A, OmniRoute Prompt Optimizer & Emergency Relay, Paseo/OpenCode, Direct SSH, HA OIDC SSO, flat `PreInvocation` hook schema (`hooks.json`), toggleable skills, and opt-out FaserF Themes (`themes/`, `cli/`, `assets/`, `scripts/generate-agy-theme.mjs`).
- Docs: [AGY Suite](agy-suite/index.md). Validated via `node --test packages/faserf-agy-suite/tests/theme.test.mjs` and `pytest packages/faserf-agy-suite/tests/`.

## Go Module (`go/updatecheck`)

Module path: `github.com/FaserF/repo-template/go/updatecheck` (`go 1.25`). Implements the exact same update-check specification and shared conformance fixtures as `faserf-update-core`.

- **`version.go`**: `NormalizeVersion`, `CompareVersions`, `IsNewer`, `IsMutableTag`, `IsDevSHA`
- **`channel.go`**: `Channel`, `ReleaseAsset`, `ReleaseInfo`, `ClassifyRelease`, `ChannelAllows`, `SelectCandidate`, `ParseDigest`, `ParseSHA256Sums`
- **`source.go`**: `CacheStore`, `Checker`, `CheckResult`, `RepoCacheEntry`, plus fallback parsers `ParseAtomReleases` and `ParseChangelogReleases`
- **Conformance tests**: `conformance_test.go` (`TestVersionConformance`, `TestChannelAndSumsConformance`)

## .NET Shared Library (`packages/FaserF.Jellyfin.Common`)

Packable NuGet library targeting `net10.0` (version `11.0.0`, published as `FaserF.Jellyfin.Common` to GitHub Packages NuGet registry) with companion test project `packages/FaserF.Jellyfin.Common.Tests`.

| Namespace / Area | Type | Purpose |
|---|---|---|
| `Concurrency` | `BoundedParallel` | Bounded concurrency execution helpers |
| `IO` | `PathSanitizer` | Safe filesystem path normalization and validation |
| `IO` | `StrmFileWriter` | Writes `.strm` files while preserving `mtime` to skip unnecessary Jellyfin rescans |
| `Library` | `DebouncedRefreshCoordinator` | Debounces bursts of changed paths before triggering library refreshes (`IDisposable`) |
| `Updates` | `GitHubReleaseChecker`, `SemVerPrecedence` | Cross-language update checker parity for Jellyfin plugins |
| `Web` | `WebIndexInjector` | Idempotent marker-based script/style injection into Jellyfin web index HTML |

## Testing & Verification

```bash
# Python lint & package test suites
ruff check packages/
pytest packages/faserf-update-core/tests/ packages/faserf-ai-core/tests/ packages/faserf-ha-templates/tests/

# Go conformance suite
cd go/updatecheck && go test -v ./...

# .NET build & conformance tests
dotnet test packages/FaserF.Jellyfin.Common.Tests/FaserF.Jellyfin.Common.Tests.csproj

# AGY suite theme & UI checks
node packages/faserf-agy-suite/scripts/generate-agy-theme.mjs --check
node packages/faserf-agy-suite/scripts/build-suite-ui.mjs --check
node --test packages/faserf-agy-suite/tests/theme.test.mjs
```

## Unified Release Attachment & Publishing

- **Python wheels (`scripts/release_publish_pkgs.py`)** — During `reusable-release.yml`, `py-packages` builds wheels/sdists for all 5 Python SDKs into `dist_py/` and attaches them to the GitHub Release.
- **NuGet, npm & Maven (`.github/workflows/publish-packages.yml`)** — Triggers on `release: [published]` (and PR validation on relevant paths):
  - `publish-nuget` tests and packs `FaserF.Jellyfin.Common` via `scripts/release_publish_pkgs.py nuget-packages` and pushes to GitHub Packages.
  - `publish-npm` runs token/Kotlin drift checks, builds/tests all 9 `@faserf/*` workspaces, and publishes changed versions.
  - `publish-maven` runs Kotlin safety checks, dynamically discovers modules from `settings.gradle.kts`, and publishes `de.faserf:*` artifacts.

## Related Documentation

- [Android & Desktop Packages](ANDROID_PACKAGES.md) — Kotlin/Android/Desktop Maven suite (`de.faserf:*`)
- [Frontend UI Kits](FRONTEND_UI.md) — `@faserf/*` npm packages and DTCG token SSoT
- [Updates Specification](updates.md) — cross-language update checker conformance contract
- [Logging Architecture](logging.md) — unified redacted logging across Python & JS

# Python, Go & .NET SDKs

In addition to frontend and Android libraries, `FaserF/repo-template` maintains shared backend SDKs across Python, Go, and .NET. These packages standardize Home Assistant integrations/add-ons, AI primitives, cross-language release update checking, CLI theming, and Jellyfin plugins.

## Toolchain Targets

| Runtime | Fleet Standard | Package Metadata / Notes |
|---|---|---|
| **Python** | **3.14 / 3.15** (CI matrix runs 3.15 with 3.14 fallback) | `requires-python` is `>=3.11` (`faserf-addon-sdk`) or `>=3.12` (other Python packages) for downstream compatibility |
| **Go** | **1.25 – 1.27** | `go 1.25` directive in `go/updatecheck/go.mod` |
| **.NET** | **.NET 10.0** (`net10.0`) | `Jellyfin.Controller` & `Jellyfin.Model` `12.4.0` (`PrivateAssets="all"`) |

All Python library packages declare zero mandatory runtime dependencies (`dependencies = []`) and expose optional extras for HTTP clients, ONNX, linting, and testing.

## Python Packages (`packages/`)

### `faserf-addon-sdk`

Standardized runtime helpers for Home Assistant add-ons and containerized apps (`packages/faserf-addon-sdk/`).

- **Auth & identity**: `addon_auth.py`, `addon_auth_tokens.py`, `addon_oidc.py`
- **Discovery & health**: `ha_addon_discovery.py`, `hardware_probe.py`, `health_routes.py`, `heartbeat_mutex.py`
- **Agent & MCP bridges**: `a2a_core.py`, `mcp_core.py`, `mcp_server.py`, `terminal_bridge.py`
- **Logging, backup & telemetry**: `logging_utils.py`, `logging_routes.py`, `backup_hooks.py`, `telemetry_hooks.py`
- **Updates & GitHub**: `github_api.py`, `release_cache.py`, `update_routes.py`
- **Optional extras**: `update` (`faserf-update-core`, `aiohttp`) and centralized `test` toolchain (`pytest`, `mypy`, `bandit`, `pyyaml`).

### `faserf-ha-templates`

Reusable base classes and utilities for Home Assistant custom integrations (`packages/faserf-ha-templates/`).

- **Core integration bases**: `coordinator_base.py`, `entity_base.py`, `diagnostics_base.py`, `repairs_base.py`, `migration_base.py`, `notify_base.py`, `update_base.py`, `self_update_base.py`
- **Config flow suite**: `config_flow_base.py`, `config_flow_helpers.py`, `config_flow_introspection.py`, `config_flow_privacy.py`, `config_flow_progress.py`, `config_flow_selectors.py`
- **Panels & standalone PWA**: `panel_base.py`, `panel_api_base.py`, `panel_loader.py`, `ws_api_base.py`, `dashboard_bundle.py`, `standalone_pwa.py`, `standalone_pwa_assets.py`, `static_files.py`, `demo_fixtures.py`
- **AI, MCP & A2A**: `a2a_router_base.py`, `agent_supervisor_base.py`, `llm_api_base.py`, `mcp_core.py`, `mcp_server_base.py`, `smart_task_router_base.py`
- **Clients & ecosystem**: `addon_client_base.py`, `addon_discovery.py`, `ecosystem.py`, `github_api_base.py`, `github_client_base.py`, `github_client_cache.py`, `google_auth_base.py`, `ha_sentinel_discovery.py`, `logging_base.py`, `opening_hours.py`, `portal_ast.py`, `scraping_base.py`
- **Optional extras**: centralized `lint` (`bandit`, `mypy`, `ruff`, type stubs) without pulling in HA Core.

### `faserf-ai-core`

Shared AI, vector search, chat protocol, and Telegram Bot API 9.x primitives (`packages/faserf-ai-core/`).

- **Top-level**: `topics.py` (canonical topic definitions), `runtime_modes.py`
- **Vector (`vector/`)**: `embedder.py` (tiered 384d ONNX/lexical embeddings), `hybrid_store.py` (pgvector hybrid RRF), `coalescer.py` (semantic coalescing), `retention.py`
- **Chat (`chat/`)**: `protocol.py`, `action_registry.py` (RBAC action registry), `local_router.py` (offline intent routing)
- **Telegram (`telegram/`)**: `bot_api9.py`, `html_renderer.py`, `draft_stream.py`, `auto_pins.py`
- **Optional extras**: `http` (`aiohttp`), `onnx` (`onnxruntime`, `numpy`), `yaml` (`pyyaml`), `test`.

### `faserf-update-core`

Unified cross-platform GitHub Releases update checker, cache, fallback parser, download verifier, and atomic swap library (`packages/faserf-update-core/`).

- **Version & channel**: `version.py`, `channel.py`, `models.py`
- **Fetching & fallbacks**: `source.py`, `github_api.py`, `atom.py`, `changelog.py`, `cache.py`, `transport.py`
- **Asset install**: `assets.py`, `download.py`, `install_fs.py`, `desktop.py`
- **Optional extras**: `aiohttp`, `httpx`, `test`.

### `faserf-ctl`

Unified app control CLI, Desktop HTTP / Android ADB transports, YAML E2E flow runner, JUnit XML reporter, and manifest coverage checker (`packages/faserf-ctl/`, Python `>=3.14`). See [App Control & E2E](app-control.md).

### `faserf-agy-theme`

Official FaserF v10 theme plugin (`packages/faserf-agy-theme/`), derived 100% from `@faserf/tokens` W3C DTCG OKLCH tokens.

- Ships `themes/faserf-{light,dark,oled}.json` (UI) and `cli/faserf-{light,dark,oled}.json` (CLI), SVG mascot assets (`assets/`), and generator scripts (`scripts/generate-agy-theme.mjs`, `scripts/update-scene.mjs`).
- Validated via `theme.test.mjs`.

## Go Module (`go/updatecheck`)

Module path: `github.com/FaserF/repo-template/go/updatecheck` (`go 1.25`). Implements the exact same update-check specification and shared conformance fixtures as `faserf-update-core`.

- **`version.go`**: `NormalizeVersion`, `CompareVersions`, `IsNewer`, `IsMutableTag`, `IsDevSHA`
- **`channel.go`**: `Channel`, `ReleaseAsset`, `ReleaseInfo`, `ClassifyRelease`, `ChannelAllows`, `SelectCandidate`, `ParseDigest`, `ParseSHA256Sums`
- **`source.go`**: `CacheStore` (`NewCacheStore`, `Get`, `Set`), `Checker` (`NewChecker`, `Check`), `CheckResult`, `RepoCacheEntry`, plus fallback parsers `ParseAtomReleases` and `ParseChangelogReleases`
- **Conformance tests**: `conformance_test.go` (`TestVersionConformance`, `TestChannelAndSumsConformance`)

## .NET Shared Library (`packages/FaserF.Jellyfin.Common`)

Packable NuGet library targeting `net10.0` (published as `FaserF.Jellyfin.Common` to GitHub Packages NuGet registry) with companion test project `packages/FaserF.Jellyfin.Common.Tests`.

| Namespace / Area | Type | Purpose |
|---|---|---|
| `Concurrency` | `BoundedParallel` | Bounded concurrency execution helpers |
| `IO` | `PathSanitizer` | Safe filesystem path normalization and validation |
| `IO` | `StrmFileWriter` | Writes `.strm` files while preserving `mtime` to skip unnecessary Jellyfin rescans |
| `Library` | `DebouncedRefreshCoordinator` | Debounces bursts of changed paths before triggering library refreshes (`IDisposable`) |
| `Updates` | `GitHubReleaseChecker`, `SemVerPrecedence` | Cross-language update checker parity for Jellyfin plugins |
| `Web` | `WebIndexInjector` | Idempotent marker-based script/style injection into Jellyfin web index HTML |

Tests (`FaserF.Jellyfin.Common.Tests`): `CommonHelpersTests.cs` and `UpdateConformanceTests.cs`.

## Testing & Verification

```bash
# Python lint & package test suites
ruff check packages/
pytest packages/faserf-update-core/tests/ packages/faserf-ai-core/tests/ packages/faserf-ha-templates/tests/

# Go conformance suite
cd go/updatecheck && go test -v ./...

# .NET build & conformance tests
dotnet test packages/FaserF.Jellyfin.Common.Tests/FaserF.Jellyfin.Common.Tests.csproj

# AGY theme validation
node --test packages/faserf-agy-theme/theme.test.mjs
```

## Unified Release Attachment & Publishing

- **Python wheels (`scripts/release_publish_pkgs.py`)** — During `reusable-release.yml`, `py-packages` aligns `packages/*/pyproject.toml` versions to the release tag, runs `ruff check packages/` and targeted `pytest` suites, builds wheels/sdists into `dist_py/`, and attaches them to the GitHub Release.
- **NuGet, npm & Maven (`.github/workflows/publish-packages.yml`)** — Triggers on `release: [published]` (and PR validation on relevant paths):
  - `publish-nuget` tests and packs `FaserF.Jellyfin.Common` via `scripts/release_publish_pkgs.py nuget-packages` and pushes via `nuget-publish` to GitHub Packages.
  - `publish-npm` runs token/Kotlin drift checks, builds/tests all 9 `@faserf/*` workspaces, and publishes changed versions.
  - `publish-maven` runs Kotlin safety checks, tests/assembles Android AARs and JVM JARs, and publishes `de.faserf:*` artifacts.

## Related Documentation

- [Android Packages](ANDROID_PACKAGES.md) — Kotlin/Android Maven suite (`de.faserf:*`)
- [Frontend UI Kits](FRONTEND_UI.md) — `@faserf/*` npm packages and DTCG token SSoT
- [Updates Specification](updates.md) — cross-language update checker conformance contract
- [Logging Architecture](logging.md) — unified redacted logging across Python & JS

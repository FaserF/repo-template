# Android, Compose & Desktop Kotlin Suite

`android-packages/` (34 modules) and `desktop-packages/` (2 modules) are Gradle multi-module suites publishing `de.faserf:*` Android AARs and pure Kotlin/JVM JARs to GitHub Packages (`https://maven.pkg.github.com/FaserF/repo-template`). All modules track the repository `VERSION` (`11.0.0`).

## Build Toolchain & Convention Plugins

- **Android Gradle Plugin (AGP)**: `9.5.3`
- **Kotlin**: `2.4.21` (Android, JVM, and Compose compiler plugins)
- **Compose BOM**: `2026.12.00` · **Coroutines**: `1.11.0` · **Media3**: `1.6.1` · **Haze**: `2.3.0`
- **Android SDK**: `compileSdk = 37.1` (`release(37) { minorApiLevel = 1 }`), `targetSdk = 38`, `minSdk = 26`
- **JDK**: Java `17` bytecode target (Temurin CI runtime)
- **Version Catalog & Convention Plugins**: `android-packages/gradle/libs.versions.toml` and `android-packages/build-logic/` (`faserf.android.library`, `faserf.android.compose`, `faserf.jvm.library`, `faserf.maven.publish`)
- **Repository policy**: `RepositoriesMode.FAIL_ON_PROJECT_REPOS` (`google()`, `mavenCentral()`)

## Module Inventory (34 Android/JVM + 2 Desktop Modules)

### Foundation, Tokens & Design System

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:design-tokens` | JVM JAR | — | DTCG `oklch()` generated Kotlin tokens (`FaserfColor`, `Brand`, `Space`, `Radius`, `Typography`, `Motion`, `Glass`, `Tv`) |
| `:network-core` | JVM JAR | — | Shared HTTP client, ETag cache, rate-limiting & resilience foundation |
| `:ai-transport-core` | JVM JAR | `:network-core` | Shared AI/LLM transport contracts & streaming client abstractions |
| `:agy-core` | JVM JAR | `:network-core` | Antigravity bridge models & runtime client primitives |
| `:compose-designsystem` | AAR + Compose | `:design-tokens` | Material 3 components, FaserF v11 themes, `FaserfSharedTransitionHost`, adaptive layout & Google TV primitives |
| `:ecosystem-core` | AAR | `:network-core` | Cross-app discovery, contracts, `Android18PlatformCompat`, `FaserfMemoryPressureGovernor`, `PixelHapticsEngine`, `FaserfQuickTileService` |
| `:automation-core` | AAR | `:ecosystem-core` | Automation rules, scheduling & trigger helpers |
| `:integration-core` | AAR + Compose | `:ecosystem-core`, `:compose-designsystem` | Shared integration connection UI & clients |
| `:settings-ui` | AAR + Compose | `:compose-designsystem`, `:ecosystem-core` | Adaptive settings host, `GoogleTvStreamerSettingsShell`, `Pixel11ProSettingsShell` |
| `:issue-reporter-core` | AAR | `:ecosystem-core` | Unified secret-redacted diagnostic report submission |
| `:pwa-engine-core` | AAR | `:ecosystem-core` | Embedded web/PWA runtime host helpers |

### Media, Casting & Cinema

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:media-core` | AAR | `:ecosystem-core` | Playback helpers, `FaserfMediaSessionController`, `TvSpatialAudioBridge` |
| `:cast-core` | JVM JAR | `:network-core` | Casting protocol abstractions |
| `:cinema-protocol-core` | JVM JAR | `:network-core` | Cinema control/sync protocol models |
| `:tv-remote-core` | AAR + Compose | `:ecosystem-core`, `:compose-designsystem` | TV remote control client & Compose UI |
| `:video-bridge-core` | AAR | `:cast-core` | Video bridge transport & stream helpers |
| `:streaming-hub-core` | JVM JAR | `:network-core` | Streaming catalog & hub primitives |

### Virtual Apps, AI & Recommendations

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:virtual-apps-core` | AAR + Compose | `:compose-designsystem`, `:ecosystem-core` | Virtual app container models & `VirtualAppsTvGrid` |
| `:hermes-virtual-apps` | AAR + Compose | `:ecosystem-core`, `:automation-core`, `:virtual-apps-core`, `:compose-designsystem`, `:agy-core` | Hermes virtual app runtime & controls |
| `:pixel-ai-core` | AAR | `:ecosystem-core`, `:ai-transport-core` | `TensorG5HardwareProfile`, 4-tier `PixelAiCoreRuntime`, `FaserfAppFunctionsRegistry`, `AppPredictionBridge`, `LocalAiEngine` |
| `:recommendation-core` | JVM JAR | `:network-core` | Cross-app recommendation ranking & contracts |
| `:plugin-core` | JVM JAR | `:ai-transport-core` | Shared plugin manifest & lifecycle contracts |
| `:app-control-core` | JVM JAR | — | Unified app control protocol codec, `ControlRegistry`, `ControlTarget` & `ControlDispatcher` |

### Connectivity, Notifications & Personalization

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:notify-core` | JVM JAR | — | Cross-platform notification envelope & presence attention schemas |
| `:notify-android` | AAR | `:notify-core`, `:network-core` | Android `RichNotificationDispatcher` & Live Updates `ProgressStyle` |
| `:messaging-hub-core` | JVM JAR | — | Unified messaging hub abstractions |
| `:app-store-core` | JVM JAR | `:network-core` | App catalog & store metadata models |
| `:google-home-core` | JVM JAR | `:ai-transport-core` | Google Home smart-home bridge models |
| `:privatedns-core` | AAR | `:ecosystem-core` | Private DNS configuration helpers |
| `:wallpaper-style-core` | JVM JAR | — | Dynamic wallpaper & style tokens |

### Updater Suite

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:updater-core` | AAR | `:notify-android`, `:network-core` | Release checking, verification & download engine |
| `:updater-shizuku` | AAR | `:updater-core` | Privileged APK install backend via Shizuku |
| `:updater-root` | AAR | `:updater-core` | Privileged APK install backend via Root |
| `:updater-ui` | AAR + Compose | `:updater-core`, `:compose-designsystem` | Update banner, changelog & install Compose UI |

### Desktop Kotlin/JVM Suite (`desktop-packages/`)

| Module | Type | Role |
|---|---|---|
| `:desktop-shell-core` | JVM JAR | Cross-platform desktop shell chrome, tray, windowing & update integration |
| `:desktop-windows-core` | JVM JAR | Windows-native taskbar, Mica/Acrylic backdrop & installer helpers |

## Platform Capability Matrices (v11)

### Google Pixel 10 Pro (Tensor G5)

- **`TensorG5HardwareProfile`** (`:pixel-ai-core`): Detects `PixelGeneration`, `TensorSoc`, `MemoryClass`, and `InferenceBudget` to size on-device inference safely.
- **4-tier `PixelAiCoreRuntime`** (`:pixel-ai-core`): Progressive LiteRT NPU / AICore GenAI / fallback execution (`NpuDelegate`, `AiCoreGenAiDelegate`, `HttpOmniRouteFallback`) surfaced through `DefaultAiCoreDetector` and `LocalAiEngine`.
- **`FaserfAppFunctionsRegistry` / Magic Cue `LocusId`** (`:pixel-ai-core`): Publishes typed agent tool specs (`FaserfAgentToolSpec`, `ToolRiskLevel`) plus `Activity.setLocusContext(LocusId, Bundle)` and dynamic `ShortcutInfoCompat` bindings for Magic Cue, Pixel Screenshots, and At-a-Glance.
- **`PixelHapticsEngine` PWLE** (`:ecosystem-core`): Progressive `HapticTier` selection with `PWLE_ENVELOPE` support on API 36+ devices reporting `areEnvelopeEffectsSupported()`.
- **Live Updates `ProgressStyle`** (`:notify-android`): Rich ongoing notifications in `RichNotificationDispatcher` with structured progress metadata.
- **LTPO 120/24Hz & Ultra HDR** (`:ecosystem-core`): `Android18PlatformCompat` hints LTPO panels to 120 Hz for spring gestures, locks 24/23.976 Hz for cinema playback, and enables wide-gamut Ultra HDR window color modes when supported.

### Android 18 Beta → Android 17 QPR3 Active Backports

- **`FaserfMemoryPressureGovernor`** (`:ecosystem-core`): `ComponentCallbacks2` memory pressure coordinator mapping trim levels (`MemoryTrimSeverity`) to ordered `MemoryEvictorEntry` caches.
- **Mandatory `WindowSizeClass` + Foldable Hinge + App-Bubbles** (`:compose-designsystem`, `:settings-ui`): `AdaptiveViewportCalculator` classifies `COMPACT`, `MEDIUM`, `EXPANDED`, and `LARGE` windows, handles `FoldableHingePosture.BOOK_HALF_OPENED` hinge occlusion gaps, and disables two-pane splits inside App-Bubbles.
- **`SharedTransitionLayout`** (`:compose-designsystem`): `FaserfSharedTransitionHost`, `ProvideFaserfAnimatedVisibilityScope`, `faserfSharedArtwork`, and `faserfSharedCardBounds`.
- **`PredictiveBackHandler`** (`:settings-ui`): Wired across `AdaptiveFaserfSettingsHost`, `GoogleTvStreamerSettingsShell`, and `Pixel11ProSettingsShell`.

### Google TV 16 Native → Google TV 11+ Progressive Matrix

- **`ProvideFaserfTvPivotScroll`** (`:compose-designsystem`, `:virtual-apps-core`): D-pad pivot scrolling anchoring focus cleanly in `VirtualAppsTvGrid` and carousels.
- **`TvGraphicsCapabilityTier`** (`:compose-designsystem`): Classifies hardware RAM/GPU tiers (`detectTvGraphicsTier`, `rememberTvGraphicsCapabilityTier`) and gates `Modifier.tvAdaptiveGlass` blur passes.
- **Dual-Path PiP** (`:compose-designsystem`): `TvPipController` resolves system vs. in-app PiP modes (`TvPipMode`, `TvPipCorner`) paired with `TvInAppPipHost`.
- **`TvDisplayQualityBridge`** (`:compose-designsystem`): Parses HDR capabilities (`TvHdrFormat`), checks API availability (`isMediaQualityApiAvailable`), and selects optimal `TvDisplayModeInfo`.
- **`TvSpatialAudioBridge` & `FaserfMediaSessionController`** (`:media-core`): Spatial audio capability bridging and unified Media3 session control.

## Dependency Overview

```mermaid
flowchart TB
  subgraph Foundation["Pure JVM Foundation"]
    DT[":design-tokens"]
    NET[":network-core"]
    AIT[":ai-transport-core"]
    NC[":notify-core"]
  end
  subgraph Core["Core AARs & Compose"]
    CDS[":compose-designsystem"]
    ECO[":ecosystem-core"]
    NA[":notify-android"]
    UC[":updater-core"]
  end
  subgraph Features["Feature Modules"]
    PAI[":pixel-ai-core"]
    MEDIA[":media-core"]
    SET[":settings-ui"]
    TVR[":tv-remote-core"]
    VA[":virtual-apps-core"]
    HVA[":hermes-virtual-apps"]
    UEXT[":updater-{ui,shizuku,root}"]
  end
  DT --> CDS
  NET --> AIT --> PAI
  NET --> ECO
  NET --> NA
  NC --> NA --> UC
  ECO --> PAI & MEDIA & SET & TVR & VA & HVA
  CDS --> SET & TVR & VA & HVA & UEXT
  UC --> UEXT
```

## Safety Gate, Local Testing & Maven Publishing

```bash
# Token SSoT parity with Kotlin/Compose tokens
node scripts/check_css_tokens.mjs --with-kotlin

# Resource-lifecycle safety static check
python3 scripts/check_kotlin_safety.py --self-test
python3 scripts/check_kotlin_safety.py android-packages

# Unit tests & release packaging (example subset)
cd android-packages
./gradlew --no-daemon :design-tokens:test :compose-designsystem:testDebugUnitTest :pixel-ai-core:testDebugUnitTest
```

- **Dynamic Maven module discovery**: Both `.github/workflows/publish-packages.yml` and `.github/workflows/reusable-android-maven-publish.yml` dynamically parse `settings.gradle.kts` when publishing `de.faserf:<module>:<VERSION>` artifacts to GitHub Packages, skipping any version whose `.pom` already returns HTTP `200`.

## Related Documentation

- [Desktop Windows Template](DESKTOP_WINDOWS_TEMPLATE.md) — companion desktop shell template
- [Python, Go & .NET SDKs](PYTHON_AND_GO_SDKS.md) — companion SDKs & unified publishing
- [Frontend UI Kits](FRONTEND_UI.md) — `@faserf/tokens` source of truth for `:design-tokens`
- [CI Workflows](CI_WORKFLOWS.md) — reusable Android APK, E2E, and Maven workflows

# Android & Kotlin Maven Suite

`android-packages/` is a Gradle multi-module suite publishing `de.faserf:*` Android AARs and pure Kotlin/JVM JARs to GitHub Packages (`https://maven.pkg.github.com/FaserF/repo-template`). All modules track the repository `VERSION` file.

## Build Toolchain

- **Android Gradle Plugin (AGP)**: `8.7.3`
- **Kotlin**: `2.0.21` (Android, JVM, and Compose compiler plugins)
- **Android SDK**: `compileSdk = 35`, `minSdk = 26`, `build-tools 35.0.0`
- **JDK**: Temurin `21`
- **Repository policy**: `RepositoriesMode.FAIL_ON_PROJECT_REPOS` (`google()`, `mavenCentral()`)

## Module Inventory (26 Modules)

All 26 modules declared in `android-packages/settings.gradle.kts`, grouped by architectural role:

### Design System & Core Platform

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:agy-core` | JVM JAR | — | Design tokens & theme primitives synced from `@faserf/tokens` |
| `:compose-designsystem` | AAR + Compose | `:agy-core` | Shared Jetpack Compose Material 3 components & FaserF v10 themes |
| `:ecosystem-core` | AAR | — | Foundational cross-app ecosystem models, discovery & contracts |
| `:automation-core` | AAR | `:ecosystem-core` | Automation rules, scheduling & trigger helpers |
| `:integration-core` | AAR + Compose | `:compose-designsystem`, `:ecosystem-core` | Shared integration connection UI & clients |
| `:settings-ui` | AAR + Compose | `:compose-designsystem`, `:ecosystem-core` | Reusable settings screens & preference components |

### Media, Casting & Cinema

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:media-core` | AAR | `:ecosystem-core` | Media playback, metadata & session helpers |
| `:cast-core` | JVM JAR | — | Casting protocol abstractions |
| `:cinema-protocol-core` | JVM JAR | — | Cinema control/sync protocol models |
| `:tv-remote-core` | AAR + Compose | `:compose-designsystem`, `:ecosystem-core` | TV remote control client & Compose UI |
| `:video-bridge-core` | AAR | — | Video bridge transport & stream helpers |
| `:streaming-hub-core` | JVM JAR | — | Streaming catalog & hub primitives |

### Virtual Apps, AI & Recommendations

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:virtual-apps-core` | AAR + Compose | `:compose-designsystem`, `:ecosystem-core` | Virtual app container models & Compose UI |
| `:hermes-virtual-apps` | AAR + Compose | `:automation-core`, `:compose-designsystem`, `:ecosystem-core` | Hermes virtual app runtime & controls |
| `:pixel-ai-core` | AAR | `:ecosystem-core` | On-device / Pixel AI integration helpers |
| `:recommendation-core` | JVM JAR | — | Cross-app recommendation ranking & contracts |
| `:plugin-core` | JVM JAR | — | Shared plugin manifest & lifecycle contracts |
| `:app-control-core` | JVM JAR | — | Unified app control protocol codec, `ControlRegistry`, `ControlTarget` & `ControlDispatcher` |

### Connectivity, Hubs & Personalization

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:messaging-hub-core` | JVM JAR | — | Unified messaging hub abstractions |
| `:app-store-core` | JVM JAR | — | App catalog & store metadata models |
| `:google-home-core` | JVM JAR | — | Google Home smart-home bridge models |
| `:privatedns-core` | AAR | `:ecosystem-core` | Private DNS configuration helpers |
| `:wallpaper-style-core` | JVM JAR | — | Dynamic wallpaper & style tokens |

### Updater Suite

| Module | Type | Internal Deps | Role |
|---|---|---|---|
| `:updater-core` | AAR | — | Release checking, verification & download engine |
| `:updater-shizuku` | AAR | `:updater-core` | Privileged APK install backend via Shizuku |
| `:updater-root` | AAR | `:updater-core` | Privileged APK install backend via Root |
| `:updater-ui` | AAR + Compose | `:compose-designsystem`, `:updater-core` | Update banner, changelog & install Compose UI |

## Dependency Layer Diagram

```mermaid
flowchart TB
  subgraph Foundation["Foundation & Pure JVM"]
    AGY[":agy-core (JVM)"]
    ECO[":ecosystem-core (AAR)"]
    UCORE[":updater-core (AAR)"]
    JVM["Standalone JVM JARs: :cast-core, :cinema-protocol-core,\n:plugin-core, :app-store-core, :google-home-core,\n:messaging-hub-core, :recommendation-core,\n:streaming-hub-core, :wallpaper-style-core"]
    VBR[":video-bridge-core (AAR)"]
  end

  subgraph UI["Design System"]
    CDS[":compose-designsystem (AAR+Compose)"]
  end

  subgraph DomainAAR["Ecosystem Feature AARs"]
    AUTO[":automation-core"]
    MEDIA[":media-core"]
    PAI[":pixel-ai-core"]
    DNS[":privatedns-core"]
  end

  subgraph ComposeUI["Compose Feature AARs"]
    HVA[":hermes-virtual-apps"]
    INT[":integration-core"]
    SET[":settings-ui"]
    TVR[":tv-remote-core"]
    VA[":virtual-apps-core"]
  end

  subgraph UpdaterExt["Updater Backends & UI"]
    USH[":updater-shizuku"]
    URT[":updater-root"]
    UUI[":updater-ui (Compose)"]
  end

  AGY --> CDS
  ECO --> AUTO
  ECO --> MEDIA
  ECO --> PAI
  ECO --> DNS
  AUTO --> HVA
  ECO --> HVA
  CDS --> HVA
  ECO --> INT
  CDS --> INT
  ECO --> SET
  CDS --> SET
  ECO --> TVR
  CDS --> TVR
  ECO --> VA
  CDS --> VA
  UCORE --> USH
  UCORE --> URT
  UCORE --> UUI
  CDS --> UUI
```

## Safety Gate & Local Testing

Before compiling release artifacts, CI executes both token drift checks and the Kotlin resource-lifecycle safety gate:

```bash
# Token SSoT parity with Kotlin/Compose tokens
node scripts/check_css_tokens.mjs --with-kotlin

# Resource-lifecycle safety static check
python3 scripts/check_kotlin_safety.py --self-test
python3 scripts/check_kotlin_safety.py android-packages

# Unit tests & release packaging (example subset)
cd android-packages
./gradlew --no-daemon :compose-designsystem:testDebugUnitTest :compose-designsystem:assembleRelease
./gradlew --no-daemon :cast-core:test :cinema-protocol-core:test :plugin-core:test :agy-core:test
```

## Maven Publishing & Consumption

### Automated Publishing

- **Primary repo workflow (`.github/workflows/publish-packages.yml`)** — `publish-maven` tests and publishes changed `de.faserf:<module>:<VERSION>` artifacts to GitHub Packages, skipping any version whose `.pom` already returns HTTP `200`.
- **Reusable workflow (`.github/workflows/reusable-android-maven-publish.yml`)** — Exposes `working_directory`, `modules`, `publish` (`false` by default), and `sdk_version` (`35`) inputs for downstream Android library repos.

> [!NOTE]
> Verify new JVM modules (`:app-store-core`, `:google-home-core`, `:messaging-hub-core`, `:recommendation-core`, `:streaming-hub-core`, `:wallpaper-style-core`) are explicitly included in the `modules` list when publishing them via `publish-packages.yml` or `reusable-android-maven-publish.yml`.

### Consuming from a Downstream Android Project

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven {
            url = uri("https://maven.pkg.github.com/FaserF/repo-template")
            credentials {
                username = providers.gradleProperty("gpr.user").orElse(providers.environmentVariable("GITHUB_ACTOR")).orNull
                password = providers.gradleProperty("gpr.key").orElse(providers.environmentVariable("GITHUB_TOKEN")).orNull
            }
        }
    }
}

// app/build.gradle.kts
dependencies {
    implementation("de.faserf:compose-designsystem:<version>")
    implementation("de.faserf:updater-core:<version>")
    implementation("de.faserf:updater-ui:<version>")
    implementation("de.faserf:updater-shizuku:<version>")
}
```

## Related Documentation

- [Python, Go & .NET SDKs](PYTHON_AND_GO_SDKS.md) — companion SDKs & unified publishing
- [Frontend UI Kits](FRONTEND_UI.md) — `@faserf/tokens` source of truth for `:agy-core`
- [CI Workflows](CI_WORKFLOWS.md) — reusable Android APK, E2E, and Maven workflows

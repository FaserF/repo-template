# FaserF Desktop & Windows 11 Compose Template

Centralized starter architecture for FaserF native Windows 11 & Linux Wayland desktop apps using **`compose-dcomp 0.5.0`**, **JDK 25 (FFM)**, **Kotlin 2.4.21**, and **Compose Multiplatform 1.13.0** — without AWT (`java.desktop` removed from jpackage runtimes).

## 1. Centralized Maven Packages (`desktop-packages/`)

Published to GitHub Packages (`https://maven.pkg.github.com/FaserF/repo-template`) and `mavenLocal()`:

| Artifact | Purpose |
| :--- | :--- |
| `de.faserf:desktop-shell-core:10.1.0` | `FaserfDesktopTheme` (guaranteed explicit `LocalContentColor`), `FaserfNavigationScaffold` (collapsible `228.dp`/`68.dp` sidebar, 10-ft TV mode, `testTag` support, pinned footer), `FaserfGlassCard`, `FaserfHeroBanner`, `FaserfContinuityBar`, `FaserfEmptyState`, `Win32DesktopChrome` (DWM dark mode, rounded corners, Mica/Acrylic, `WM_SETICON`), `Win32SystemTray` (FFM `Shell_NotifyIconW` + `CreatePopupMenu`). |
| `de.faserf:desktop-windows-core:10.1.0` | Pure JDK 25 FFM Windows utilities: `WindowsRegistry`, `WindowPlacement`, `DisplayRecovery`, `WindowsDisplay`, `WindowsDisplayMatching`, `WindowsToastBridge`, `WindowsPermissionsInspector`, `WindowsAccessibility`, `XInputGamepads`, `DesktopSecretStore` (Win32 DPAPI), `Appcast`/`UpdateSignature`/`WindowsUpdater`, and `DesktopControlServer`/`DesktopControlCli` (`AttachConsole(-1)`, loopback Bearer `control.json`) built on `de.faserf:app-control-core:10.1.0`. |

> **JDK Unification:** Use **Temurin JDK 25** as the default `JAVA_HOME` for both Android (`AGP 9.x` / Gradle `9.9.4`) and isolated Desktop builds (`kotlin { jvmToolchain(25) }`), while keeping the Android bytecode target at JVM 17.

## 2. Single-Source Cross-Platform Icon Generator

Define `app-identity.json` once and generate all platform icons from a single Android Vector Drawable XML, SVG, or PNG:

```bash
python scripts/generate_app_icons.py \
  --identity app-identity.json \
  --out-dir build/icons \
  --targets all
```

Generates:

- **Windows:** multi-res `<name>.ico` (16..256), `tray.ico`, `icon-{16..512}.png`, full MSIX logo/tile suite.
- **Android:** adaptive `ic_launcher_foreground`/`background`/`monochrome`, `mipmap-{mdpi..xxxhdpi}`, `tv_banner.png` (`320x180`).
- **Web/PWA:** `favicon.ico`, `favicon-32x32.png`, `apple-touch-icon.png` (`180x180`), `icon-192.png`, `icon-512.png`, `icon-maskable-512.png`.
- **Linux / macOS:** `hicolor/{16..512}x.../apps/<appId>.png` and `<name>.icns`.

## 3. Reusable Windows Packaging (`scripts/windows-packaging/`)

Parameterized via `app-identity.json` (`appName`, `exeName`, `publisher`, `urlScheme`, `version`):

```powershell
# Inno Setup 6 installer + portable ZIP
scripts/windows-packaging/build-installer.ps1 -IdentityPath app-identity.json -X64AppDir dist/x64 -OutputDir out

# Windows MSIX bundle
scripts/windows-packaging/build-msix.ps1 -IdentityPath app-identity.json -X64AppDir dist/x64 -AssetsDir build/icons/windows/msix -OutputDir out
```

> **Prerelease Versioning (`dev` / `beta` / `nightly` / `rc`):** Windows `jpackage --app-version`, Inno Setup `VersionInfoVersion`, and MSIX `Identity/@Version` require numeric `MAJOR.MINOR.PATCH(.0)` versions. All templates and packaging scripts normalize SemVer prerelease/build suffixes (`0.10.1-beta.1`, `0.10.1-rc.2`, `0.10.1-dev0`, `0.10.1-nightly.20261228`) to `MAJOR.MINOR.PATCH` automatically while preserving the full SemVer string for `AppVersion` and JAR manifests.

## 4. Starter Template (`templates/desktop-windows-compose/`)

Copy `templates/desktop-windows-compose/` into a new repository, customize `app-identity.json`, run `generate_app_icons.py`, and use `.github/workflows/reusable-desktop-e2e.yml@v10` (`java_version: "25"`, optional `desktop_dir`).

# Android Core Template (`templates/android-core`)

Reusable Kotlin components for FaserF Android & Android TV apps:

- **`updater/AppUpdater.kt`** — Dual-mode GitHub Releases APK self-updater (`PackageInstaller` with `USER_ACTION_NOT_REQUIRED` on Android 12+ and automatic 1-tap system dialog fallback on Android 11 / TV / first install).
- **`updater/UpdateResultReceiver.kt`** — Receives `PackageInstaller` commit status callbacks and persists update outcomes.
- **`updater/UpdateWorker.kt`** — `WorkManager` periodic daily update checker (`NetworkType.CONNECTED`, configurable interval).
- **`adb/AdbCommandRouter.kt`** — Standardized `DEBUG_CMD` ADB broadcast router for local prefs, updater control, WebView/PWA settings bridge, media controls, and JSON state/prefs dumps.

## Required Manifest & Gradle Setup

- Permission: `<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />`
- Receiver: `<receiver android:name="de.faserf.androidcore.updater.UpdateResultReceiver" android:exported="false" />`
- Dependency: `implementation("androidx.work:work-runtime-ktx:2.10.0")`

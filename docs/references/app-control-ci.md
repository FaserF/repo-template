---
title: Reusable Desktop & Android E2E CI Reference
sidebar:
  label: Desktop & Android E2E CI
---

Reusable GitHub Actions workflows for automated Desktop and Android E2E verification (`@v10`).

## `reusable-desktop-e2e.yml`

Runs two parallel jobs with finite timeouts (`<= 30m`) and non-tag concurrency cancellation:

1. **`windows-e2e` (`windows-latest`, 30m)**:
   - Installs `faserf-ctl` from `FaserF/repo-template` (`template_ref`).
   - Downloads the Inno Setup EXE artifact (`installer_artifact_name`).
   - Executes silent per-user install (`/VERYSILENT /SUPPRESSMSGBOXES /NORESTART /CURRENTUSER /DIR=...`).
   - Optionally starts `mock_server_cmd`, launches the app with `--control-api <port> --data-dir <dir>`, waits for `control.json` + `faserf-ctl ping`, and runs `common_flows_dir` + `flows_dir`.
   - Stops processes, executes silent uninstall (`unins*.exe /VERYSILENT`), verifies binary removal, and uploads `.e2e-out/` artifacts (screenshots, logs, JUnit XML).
2. **`linux-compose-e2e` (`ubuntu-latest`, 25m)**:
   - Sets up Temurin JDK 21 (`actions/setup-java@v6`) and Gradle (`gradle/actions/setup-gradle@v6`).
   - Optionally brings up `docker_compose_file` fixtures.
   - Runs Compose Desktop UI tests (`gradle_test_task`) under `xvfb-run`.
   - Tears down fixtures and uploads test reports.

## `reusable-android-e2e.yml`

Uses a **uniform containerized Virtual Android runtime** across both self-hosted Dell workers (`["self-hosted", "linux", "dell-worker"]`) and `ubuntu-latest`:

- **Prebuilt image**: `ghcr.io/faserf/virtual-android:15` (built from `docker/virtual-android/Dockerfile` over `redroid/redroid:15.0.0_64only-latest` via `build-virtual-android.yml`; falls back automatically to local Dockerfile build or upstream `redroid:15`).
- **Provisioning**: Runs `docker/virtual-android/provision-android.sh` to install the APK **without** pre-granting runtime permissions (no `adb install -g`), optionally set Default HOME Launcher (`set_home_launcher`), and trigger HA Dev OIDC / central account sync via `faserf-ctl` when env vars are set.
- **Connection strategy**: Reuses `adb_target` / `VIRTUAL_ANDROID_ADB` when provided and reachable; otherwise boots an ephemeral local Redroid container with `androidboot.redroid_gpu_mode=guest` and `androidboot.use_memfd=1` on `127.0.0.1:5555` and cleans it up on exit.
- **Test runners**:
  - `faserf-ctl` flows via `common_flows_dir` and `ctl_flows_dir` (`--target adb`, emits `.e2e-out/android-ctl-junit.xml`).
  - Maestro (`maestro_flows_dir`), UIAutomator (`uiautomator_test_package`), D-pad smoke keys, and custom `verify_script`.
- **Diagnostics**: Captures `dumpsys gfxinfo`, screenshot (`e2e-screen.png`), and `logcat.txt` with fatal/ANR detection (`fail_on_crash`).

## Example Caller

```yaml
jobs:
  desktop-e2e:
    uses: FaserF/repo-template/.github/workflows/reusable-desktop-e2e.yml@v10
    with:
      installer_artifact_name: windows-installer
      flows_dir: e2e/flows/desktop
      common_flows_dir: e2e/flows/common
      docker_compose_file: e2e/fixtures/docker-compose.yml

  android-e2e:
    uses: FaserF/repo-template/.github/workflows/reusable-android-e2e.yml@v10
    with:
      apk_artifact_name: android-debug-apk
      package_name: app.flick.tv
      ctl_flows_dir: e2e/flows/android
      common_flows_dir: e2e/flows/common
```

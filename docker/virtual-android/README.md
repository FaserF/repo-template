# FaserF Virtual Android 15

Reusable multi-arch (`linux/amd64`, `linux/arm64`) Redroid Android 15 container image (`ghcr.io/faserf/virtual-android:15`), Compose stack, and universal provisioning script for CI runners, Dell Precision, Oracle VM, and local development.

## Quick Start

```bash
# Start headless Virtual Android (ADB on 127.0.0.1:5555)
docker compose -f docker/virtual-android/docker-compose.yml up -d

# Optional scrcpy-web UI on 127.0.0.1:8000
docker compose -f docker/virtual-android/docker-compose.yml --profile web up -d

# Provision an APK as default HOME launcher (without pre-granting runtime permissions)
bash docker/virtual-android/provision-android.sh \
  --target 127.0.0.1:5555 \
  --apk app/build/outputs/apk/debug/app-debug.apk \
  --package app.flick.tv \
  --set-home
```

## Optional Account Sync Environment Variables

When `faserf-ctl` is installed and any of the following env vars are exported, `provision-android.sh` invokes `accounts.sync` via `faserf-ctl --target adb`:

- `FASERF_E2E_HA_URL`
- `FASERF_E2E_HUB_URL`
- `FASERF_E2E_SYNC_TOKEN`
- `FASERF_E2E_JELLYFIN_URL`
- `FASERF_E2E_SEERR_URL`

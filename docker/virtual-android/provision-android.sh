#!/usr/bin/env bash
# Universal Virtual Android provisioning helper for all FaserF Android repositories.
# - Waits for ADB + sys.boot_completed=1
# - Installs APK if provided WITHOUT pre-granting runtime permissions (no `-g`)
# - Optionally sets target package/activity as Default HOME Launcher
# - Optionally triggers HA Dev OIDC + central account sync via faserf-ctl when env vars are set
set -euo pipefail

ADB_TARGET="${ADB_TARGET:-127.0.0.1:5555}"
APK_PATH="${APK_PATH:-}"
PACKAGE_NAME="${PACKAGE_NAME:-}"
HOME_ACTIVITY="${HOME_ACTIVITY:-}"
SET_HOME_LAUNCHER="${SET_HOME_LAUNCHER:-false}"
BOOT_TIMEOUT_SECONDS="${BOOT_TIMEOUT_SECONDS:-120}"
PROVISION_PROFILE="${PROVISION_PROFILE:-ci}"
PROVISION_WITH_STORES="${PROVISION_WITH_STORES:-false}"
PROVISION_APPLY_DEFAULTS="${PROVISION_APPLY_DEFAULTS:-false}"
PROVISION_LAUNCHER_REPO="${PROVISION_LAUNCHER_REPO:-FaserF/Cevlon}"

while [ "$#" -gt 0 ]; do
  case "$1" in
    --target) ADB_TARGET="$2"; shift 2 ;;
    --apk) APK_PATH="$2"; shift 2 ;;
    --package) PACKAGE_NAME="$2"; shift 2 ;;
    --home-activity) HOME_ACTIVITY="$2"; SET_HOME_LAUNCHER="true"; shift 2 ;;
    --set-home) SET_HOME_LAUNCHER="true"; shift ;;
    --boot-timeout) BOOT_TIMEOUT_SECONDS="$2"; shift 2 ;;
    --profile) PROVISION_PROFILE="$2"; shift 2 ;;
    --with-stores) PROVISION_WITH_STORES="true"; shift ;;
    --apply-defaults) PROVISION_APPLY_DEFAULTS="true"; shift ;;
    --launcher-repo) PROVISION_LAUNCHER_REPO="$2"; shift 2 ;;
    *) echo "Unknown argument: $1" >&2; exit 2 ;;
  esac
done

if ! command -v adb >/dev/null 2>&1; then
  echo "ERROR: adb binary not found in PATH" >&2
  exit 1
fi

echo "[provision-android] Waiting for $ADB_TARGET (timeout ${BOOT_TIMEOUT_SECONDS}s)..."
DEADLINE=$((SECONDS + BOOT_TIMEOUT_SECONDS))
BOOTED="false"
while [ "$SECONDS" -lt "$DEADLINE" ]; do
  timeout 10 adb connect "$ADB_TARGET" >/dev/null 2>&1 || true
  BOOT_OK="$(timeout 10 adb -s "$ADB_TARGET" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
  if [ "$BOOT_OK" = "1" ]; then
    BOOTED="true"
    break
  fi
  sleep 2
done
if [ "$BOOTED" != "true" ]; then
  echo "ERROR: Virtual Android target '$ADB_TARGET' did not complete boot in ${BOOT_TIMEOUT_SECONDS}s" >&2
  exit 1
fi

# Install APK WITHOUT `-g` so real runtime permission UX/dialogs are always validated.
if [ -n "$APK_PATH" ]; then
  if [ ! -f "$APK_PATH" ]; then
    echo "ERROR: APK file not found: $APK_PATH" >&2
    exit 1
  fi
  echo "[provision-android] Installing APK (no pre-granted permissions): $APK_PATH"
  if ! INSTALL_OUT="$(adb -s "$ADB_TARGET" install -r "$APK_PATH" 2>&1)"; then
    echo "$INSTALL_OUT"
    if [ -n "$PACKAGE_NAME" ] && echo "$INSTALL_OUT" | grep -Eq "INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_FAILED_VERSION_DOWNGRADE"; then
      echo "[provision-android] Reinstalling cleanly after signature/version mismatch..."
      adb -s "$ADB_TARGET" uninstall "$PACKAGE_NAME" || true
      adb -s "$ADB_TARGET" install -r "$APK_PATH"
    else
      exit 1
    fi
  else
    echo "$INSTALL_OUT"
  fi
fi

# Optionally register Default HOME Launcher (no extra runtime permissions granted).
if [ "$SET_HOME_LAUNCHER" = "true" ]; then
  TARGET_HOME="$HOME_ACTIVITY"
  if [ -z "$TARGET_HOME" ] && [ -n "$PACKAGE_NAME" ]; then
    TARGET_HOME="$(adb -s "$ADB_TARGET" shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME "$PACKAGE_NAME" 2>/dev/null | tail -n 1 | tr -d '\r\n' || true)"
  fi
  if [ -n "$TARGET_HOME" ] && [[ "$TARGET_HOME" == */* ]]; then
    echo "[provision-android] Setting default HOME launcher: $TARGET_HOME"
    adb -s "$ADB_TARGET" shell cmd package set-home-activity "$TARGET_HOME" || true
  else
    echo "[provision-android] Warning: could not resolve HOME activity for '${PACKAGE_NAME:-unset}'"
  fi
fi

# Optionally trigger HA Dev OIDC + central account sync when env vars and faserf-ctl are present.
if command -v faserf-ctl >/dev/null 2>&1 && [ -n "$PACKAGE_NAME" ]; then
  if [ -n "${FASERF_E2E_HA_URL:-}" ] || [ -n "${FASERF_E2E_HUB_URL:-}" ]; then
    echo "[provision-android] Triggering HA Dev OIDC / central account sync via faserf-ctl..."
    SYNC_ARGS="$(python3 -c '
import json, os
payload = {
    k: v for k, v in {
        "haUrl": os.environ.get("FASERF_E2E_HA_URL"),
        "hubUrl": os.environ.get("FASERF_E2E_HUB_URL"),
        "token": os.environ.get("FASERF_E2E_SYNC_TOKEN"),
        "jellyfinUrl": os.environ.get("FASERF_E2E_JELLYFIN_URL"),
        "seerrUrl": os.environ.get("FASERF_E2E_SEERR_URL"),
    }.items() if v
}
print(json.dumps(payload))
')"
    faserf-ctl --target adb --serial "$ADB_TARGET" --package "$PACKAGE_NAME" \
      action accounts.sync --args "$SYNC_ARGS" || true
  fi
fi

# Ensure local loopback ADB stays available for the Launcher APK's on-device self-ADB
# without requiring external Tailnet/LAN exposure of port 5555.
adb -s "$ADB_TARGET" shell setprop service.adb.tcp.port 5555 >/dev/null 2>&1 || true

# Install optional stores (F-Droid / Aurora), launcher release, defaults, and profile permissions.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
if [ -f "$SCRIPT_DIR/provision-apps.sh" ]; then
  if [ "$PROVISION_WITH_STORES" = "true" ] || [ "$PROVISION_PROFILE" = "testbed" ] || [ "$PROVISION_APPLY_DEFAULTS" = "true" ] || [ -n "$PROVISION_LAUNCHER_REPO" ] || [ -n "${PROVISION_EXTRA_APKS:-}" ] || [ -n "${PROVISION_EXTRA_APK_URLS:-}" ]; then
    ADB_TARGET="$ADB_TARGET" \
    PACKAGE_NAME="$PACKAGE_NAME" \
    PROVISION_PROFILE="$PROVISION_PROFILE" \
    PROVISION_INSTALL_FDROID="${PROVISION_INSTALL_FDROID:-$PROVISION_WITH_STORES}" \
    PROVISION_INSTALL_AURORA="${PROVISION_INSTALL_AURORA:-$PROVISION_WITH_STORES}" \
    PROVISION_APPLY_DEFAULTS="$PROVISION_APPLY_DEFAULTS" \
    PROVISION_LAUNCHER_REPO="$PROVISION_LAUNCHER_REPO" \
    bash "$SCRIPT_DIR/provision-apps.sh"
  fi
fi

echo "[provision-android] Provisioning complete for $ADB_TARGET"

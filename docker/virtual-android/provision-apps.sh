#!/usr/bin/env bash
# Idempotent app & permission provisioner for Virtual Android (F-Droid, Aurora Store, Launchers, Defaults).
# Invoked by provision-android.sh or standalone.
set -euo pipefail

ADB_TARGET="${ADB_TARGET:-127.0.0.1:5555}"
CACHE_DIR="${PROVISION_CACHE_DIR:-/tmp/faserf-android-apks}"
PROFILE="${PROVISION_PROFILE:-ci}"
INSTALL_FDROID="${PROVISION_INSTALL_FDROID:-false}"
INSTALL_AURORA="${PROVISION_INSTALL_AURORA:-false}"
APPLY_DEFAULTS="${PROVISION_APPLY_DEFAULTS:-false}"
LAUNCHER_REPO="${PROVISION_LAUNCHER_REPO:-}"
EXTRA_APKS="${PROVISION_EXTRA_APKS:-}"
EXTRA_APK_URLS="${PROVISION_EXTRA_APK_URLS:-}"
FDROID_APK_URL="${FDROID_APK_URL:-https://f-droid.org/F-Droid.apk}"
AURORA_APK_URL="${AURORA_APK_URL:-}"
HTTP_PROXY_VALUE="${ANDROID_HTTP_PROXY:-}"
HTTP_PROXY_EXCLUSION="${ANDROID_HTTP_PROXY_EXCLUSION:-localhost,127.0.0.1}"

mkdir -p "$CACHE_DIR"

log() {
  echo "[provision-apps] $*"
}

adb_cmd() {
  adb -s "$ADB_TARGET" "$@"
}

is_installed() {
  adb_cmd shell pm list packages "$1" 2>/dev/null | grep -qx "package:$1"
}

grant_if_possible() {
  local pkg="$1"
  local perm="$2"
  adb_cmd shell pm grant "$pkg" "$perm" >/dev/null 2>&1 || true
}

appops_allow() {
  local pkg="$1"
  local op="$2"
  adb_cmd shell appops set "$pkg" "$op" allow >/dev/null 2>&1 || true
}

download_file() {
  local url="$1"
  local dest="$2"
  if command -v curl >/dev/null 2>&1; then
    curl -fsSL --retry 3 --connect-timeout 10 "$url" -o "$dest"
  elif command -v wget >/dev/null 2>&1; then
    wget -qO "$dest" "$url"
  else
    log "ERROR: Neither curl nor wget available to download $url"
    return 1
  fi
}

install_apk_safe() {
  local apk="$1"
  local pkg="${2:-}"
  if [ ! -s "$apk" ]; then
    log "ERROR: APK missing or empty: $apk"
    return 1
  fi
  if ! out="$(adb_cmd install -r "$apk" 2>&1)"; then
    if [ -n "$pkg" ] && echo "$out" | grep -Eq "INSTALL_FAILED_UPDATE_INCOMPATIBLE|INSTALL_FAILED_VERSION_DOWNGRADE"; then
      log "Reinstalling $pkg after signature/version mismatch..."
      adb_cmd uninstall "$pkg" >/dev/null 2>&1 || true
      adb_cmd install -r "$apk"
    else
      log "Install failed for $apk: $out"
      return 1
    fi
  fi
}

resolve_aurora_url() {
  if [ -n "$AURORA_APK_URL" ]; then
    echo "$AURORA_APK_URL"
    return 0
  fi
  # Fetch latest official Aurora Store APK URL via GitLab releases API.
  python3 - <<'PY' 2>/dev/null || true
import json, urllib.request
req = urllib.request.Request(
    "https://gitlab.com/api/v4/projects/AuroraOSS%2FAuroraStore/releases/permalink/latest",
    headers={"User-Agent": "faserf-virtual-android-provisioner"},
)
with urllib.request.urlopen(req, timeout=15) as r:
    data = json.loads(r.read().decode("utf-8"))
for link in data.get("assets", {}).get("links", []):
    url = str(link.get("direct_asset_url") or link.get("url") or "")
    if url.endswith(".apk") and "preload" not in url.lower():
        print(url)
        break
PY
}

resolve_github_apk_url() {
  local repo="$1"
  python3 - "$repo" <<'PY' 2>/dev/null || true
import json, sys, urllib.request
repo = sys.argv[1]
req = urllib.request.Request(
    f"https://api.github.com/repos/{repo}/releases/latest",
    headers={"User-Agent": "faserf-virtual-android-provisioner", "Accept": "application/vnd.github+json"},
)
with urllib.request.urlopen(req, timeout=15) as r:
    data = json.loads(r.read().decode("utf-8"))
assets = [a for a in data.get("assets", []) if str(a.get("name", "")).endswith(".apk")]
# Prefer release / standard APKs over debug/tv-only if multiple exist.
assets.sort(key=lambda a: (
    "debug" in a["name"].lower(),
    "universal" not in a["name"].lower() and "release" not in a["name"].lower(),
    len(a["name"]),
))
if assets:
    print(assets[0]["browser_download_url"])
PY
}

if [ "$APPLY_DEFAULTS" = "true" ]; then
  log "Applying sensible testbed defaults..."
  adb_cmd shell svc power stayon true >/dev/null 2>&1 || true
  adb_cmd shell settings put global stay_on_while_plugged_in 7 >/dev/null 2>&1 || true
  adb_cmd shell settings put system screen_off_timeout 2147483647 >/dev/null 2>&1 || true
  adb_cmd shell settings put global window_animation_scale 0.5 >/dev/null 2>&1 || true
  adb_cmd shell settings put global transition_animation_scale 0.5 >/dev/null 2>&1 || true
  adb_cmd shell settings put global animator_duration_scale 0.5 >/dev/null 2>&1 || true
  adb_cmd shell settings put secure show_ime_with_hard_keyboard 0 >/dev/null 2>&1 || true
fi

if [ -n "$HTTP_PROXY_VALUE" ]; then
  log "Configuring Android global HTTP proxy..."
  adb_cmd shell settings put global http_proxy "$HTTP_PROXY_VALUE" >/dev/null 2>&1 || true
  adb_cmd shell settings put global global_http_proxy_exclusion_list "$HTTP_PROXY_EXCLUSION" >/dev/null 2>&1 || true
fi

if [ "$INSTALL_FDROID" = "true" ]; then
  if ! is_installed "org.fdroid.fdroid"; then
    log "Installing F-Droid..."
    fdroid_apk="$CACHE_DIR/F-Droid.apk"
    [ -s "$fdroid_apk" ] || download_file "$FDROID_APK_URL" "$fdroid_apk"
    install_apk_safe "$fdroid_apk" "org.fdroid.fdroid"
  else
    log "F-Droid already installed."
  fi
  appops_allow "org.fdroid.fdroid" "REQUEST_INSTALL_PACKAGES"
  grant_if_possible "org.fdroid.fdroid" "android.permission.POST_NOTIFICATIONS"
fi

if [ "$INSTALL_AURORA" = "true" ]; then
  if ! is_installed "com.aurora.store"; then
    aurora_url="$(resolve_aurora_url || true)"
    if [ -n "$aurora_url" ]; then
      log "Installing Aurora Store from $aurora_url..."
      aurora_apk="$CACHE_DIR/AuroraStore.apk"
      download_file "$aurora_url" "$aurora_apk" && install_apk_safe "$aurora_apk" "com.aurora.store" || \
        log "WARNING: Aurora Store download/install failed (continuing)."
    else
      log "WARNING: Could not resolve Aurora Store APK URL (continuing)."
    fi
  else
    log "Aurora Store already installed."
  fi
  appops_allow "com.aurora.store" "REQUEST_INSTALL_PACKAGES"
  grant_if_possible "com.aurora.store" "android.permission.POST_NOTIFICATIONS"
fi

if [ -n "$LAUNCHER_REPO" ]; then
  launcher_url="$(resolve_github_apk_url "$LAUNCHER_REPO" || true)"
  if [ -n "$launcher_url" ]; then
    log "Installing launcher from $LAUNCHER_REPO ($launcher_url)..."
    launcher_apk="$CACHE_DIR/launcher-latest.apk"
    download_file "$launcher_url" "$launcher_apk" && install_apk_safe "$launcher_apk" "${PACKAGE_NAME:-}" || \
      log "WARNING: Launcher download/install failed (continuing)."
  else
    log "WARNING: Could not resolve release APK for $LAUNCHER_REPO"
  fi
fi

if [ -n "$EXTRA_APKS" ]; then
  IFS=',' read -ra apk_list <<< "$EXTRA_APKS"
  for path in "${apk_list[@]}"; do
    path="$(echo "$path" | xargs)"
    [ -n "$path" ] && [ -f "$path" ] && { log "Installing extra APK: $path"; install_apk_safe "$path" || true; }
  done
fi

if [ -n "$EXTRA_APK_URLS" ]; then
  IFS=',' read -ra url_list <<< "$EXTRA_APK_URLS"
  idx=0
  for url in "${url_list[@]}"; do
    url="$(echo "$url" | xargs)"
    [ -z "$url" ] && continue
    idx=$((idx + 1))
    dest="$CACHE_DIR/extra-$idx.apk"
    log "Installing extra APK from URL #$idx..."
    download_file "$url" "$dest" && install_apk_safe "$dest" || log "WARNING: Extra APK #$idx failed."
  done
fi

if [ "$PROFILE" = "testbed" ] && [ -n "${PACKAGE_NAME:-}" ] && is_installed "$PACKAGE_NAME"; then
  log "Applying testbed permissions for $PACKAGE_NAME..."
  grant_if_possible "$PACKAGE_NAME" "android.permission.WRITE_SECURE_SETTINGS"
  grant_if_possible "$PACKAGE_NAME" "android.permission.DUMP"
  grant_if_possible "$PACKAGE_NAME" "android.permission.POST_NOTIFICATIONS"
  grant_if_possible "$PACKAGE_NAME" "android.permission.READ_CALENDAR"
  grant_if_possible "$PACKAGE_NAME" "android.permission.READ_CONTACTS"
  appops_allow "$PACKAGE_NAME" "SYSTEM_ALERT_WINDOW"
  appops_allow "$PACKAGE_NAME" "GET_USAGE_STATS"
  appops_allow "$PACKAGE_NAME" "REQUEST_INSTALL_PACKAGES"
  adb_cmd shell settings put secure enabled_accessibility_services "${PACKAGE_NAME}/de.faserf.hamqtt.LauncherAccessibilityService" >/dev/null 2>&1 || true
  adb_cmd shell settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true
  if [ -n "${CEVLON_COMPANION_TOKEN:-}" ]; then
    log "Seeding zero-click Cevlon Companion Bearer token hash (no manual PIN)..."
    TOKEN_HASH="$(printf '%s' "$CEVLON_COMPANION_TOKEN" | sha256sum | awk '{print $1}')"
    NOW_MS="$(python3 -c 'import time; print(int(time.time()*1000))')"
    AUTH_XML="<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"paired_devices\">[{\"id\":\"ci-auto\",\"name\":\"CI/HA Auto\",\"ip\":\"127.0.0.1\",\"hash\":\"${TOKEN_HASH}\",\"paired_at\":${NOW_MS},\"last_seen\":${NOW_MS}}]</string></map>"
    PKG_UID="$(adb_cmd shell stat -c '%u:%g' "/data/data/${PACKAGE_NAME}" 2>/dev/null | tr -d '\r\n' || true)"
    adb_cmd shell "mkdir -p /data/data/${PACKAGE_NAME}/shared_prefs && printf '%s' '${AUTH_XML}' > /data/data/${PACKAGE_NAME}/shared_prefs/faserf_companion_auth.xml && ${PKG_UID:+chown ${PKG_UID} /data/data/${PACKAGE_NAME}/shared_prefs/faserf_companion_auth.xml &&} chmod 660 /data/data/${PACKAGE_NAME}/shared_prefs/faserf_companion_auth.xml" >/dev/null 2>&1 || true
    adb_cmd shell "am force-stop ${PACKAGE_NAME} && am start-foreground-service -n ${PACKAGE_NAME}/de.faserf.hamqtt.HaMqttBridgeService" >/dev/null 2>&1 || true
  fi
fi

log "Done (profile=$PROFILE)."

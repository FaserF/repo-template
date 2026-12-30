#!/usr/bin/env bash
# Dual-backend Android E2E boot helper for reusable-android-e2e.yml.
# Resolution order:
#   1. External ADB endpoint (adb_target / VIRTUAL_ANDROID_ADB)
#   2. Local Redroid Docker container (when binderfs or binder_linux exists)
#   3. Headless KVM Android Emulator AVD (phone API 35 or tv API 34)
set -euo pipefail

TARGET="${INPUT_ADB_TARGET:-${SECRET_ADB_TARGET:-${VAR_ADB_TARGET:-${VIRTUAL_ANDROID_ADB:-}}}}"
VIRTUAL_ANDROID_IMAGE="${VIRTUAL_ANDROID_IMAGE:-ghcr.io/faserf/virtual-android:15}"
DEVICE_PROFILE="${DEVICE_PROFILE:-phone}"
EMULATOR_API_LEVEL="${EMULATOR_API_LEVEL:-}"
ENABLE_EMULATOR_FALLBACK="${ENABLE_EMULATOR_FALLBACK:-true}"
CONTINUE_UNAVAILABLE="${CONTINUE_UNAVAILABLE:-false}"
STARTED_CONTAINER="false"
STARTED_EMULATOR="false"
BACKEND="none"

if [ -z "$EMULATOR_API_LEVEL" ]; then
  if [ "$DEVICE_PROFILE" = "tv" ]; then
    EMULATOR_API_LEVEL="36"
  else
    EMULATOR_API_LEVEL="35"
  fi
fi

mkdir -p .e2e-out

emit_output() {
  local key="$1" val="$2"
  if [ -n "${GITHUB_OUTPUT:-}" ]; then
    echo "${key}=${val}" >> "$GITHUB_OUTPUT"
  fi
}

ensure_adb() {
  if command -v adb >/dev/null 2>&1; then
    return 0
  fi
  if [ -n "${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}" ]; then
    export PATH="${ANDROID_SDK_ROOT:-$ANDROID_HOME}/platform-tools:$PATH"
  fi
  if ! command -v adb >/dev/null 2>&1 && command -v apt-get >/dev/null 2>&1; then
    sudo apt-get update -qq && sudo apt-get install -y --no-install-recommends adb >/dev/null
  fi
}

probe_adb() {
  local ep="$1"
  local rel=""
  timeout 15 adb connect "$ep" >/dev/null 2>&1 || true
  rel="$(timeout 15 adb -s "$ep" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r\n' || true)"
  if [ -n "$rel" ]; then
    printf '%s\n' "$rel" > /tmp/android_ver.txt
    return 0
  fi
  return 1
}

try_redroid() {
  command -v docker >/dev/null 2>&1 || return 1
  command -v adb >/dev/null 2>&1 || return 1
  local binder_args=""
  if [ -d /dev/binderfs ]; then
    binder_args="-v /dev/binderfs:/dev/binderfs:rw"
  elif sudo modprobe binder_linux devices="binder,hwbinder,vndbinder" 2>/dev/null; then
    binder_args=""
  else
    echo "::notice::No binderfs/binder_linux available; skipping Redroid container backend."
    return 1
  fi
  local img="$VIRTUAL_ANDROID_IMAGE"
  if ! docker image inspect "$img" >/dev/null 2>&1 && ! docker pull "$img" >/dev/null 2>&1; then
    if [ -f ".repo-template/docker/virtual-android/Dockerfile" ]; then
      docker build -t faserf-virtual-android:local .repo-template/docker/virtual-android >/dev/null 2>&1 && img="faserf-virtual-android:local" || img="redroid/redroid:15.0.0_64only-latest"
    else
      img="redroid/redroid:15.0.0_64only-latest"
    fi
  fi
  echo "Starting Virtual Android Redroid container ($img)..."
  docker rm -f faserf-virtual-android >/dev/null 2>&1 || true
  # shellcheck disable=SC2086
  docker run -d --name faserf-virtual-android --privileged $binder_args \
    -p 127.0.0.1:5555:5555 \
    "$img" \
    androidboot.redroid_gpu_mode=guest \
    androidboot.use_memfd=1 >/dev/null
  STARTED_CONTAINER="true"
  local ep="127.0.0.1:5555"
  for _ in $(seq 1 40); do
    if probe_adb "$ep"; then
      local boot_ok
      boot_ok="$(timeout 10 adb -s "$ep" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
      if [ "$boot_ok" = "1" ]; then
        TARGET="$ep"
        BACKEND="redroid"
        return 0
      fi
    fi
    sleep 3
  done
  docker logs --tail 50 faserf-virtual-android || true
  docker rm -f faserf-virtual-android >/dev/null 2>&1 || true
  STARTED_CONTAINER="false"
  return 1
}

try_kvm_emulator() {
  [ "$ENABLE_EMULATOR_FALLBACK" = "true" ] || return 1
  if [ ! -e /dev/kvm ]; then
    echo "::notice::/dev/kvm not present; skipping Android Emulator fallback."
    return 1
  fi
  local sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
  if [ -z "$sdk" ]; then
    echo "::notice::ANDROID_SDK_ROOT/ANDROID_HOME not set; skipping Android Emulator fallback."
    return 1
  fi
  export PATH="$sdk/cmdline-tools/latest/bin:$sdk/emulator:$sdk/platform-tools:$PATH"
  sudo chmod 666 /dev/kvm 2>/dev/null || true

  local sys_img avd_profile
  if [ "$DEVICE_PROFILE" = "tv" ]; then
    sys_img="system-images;android-${EMULATOR_API_LEVEL};android-tv;x86_64"
    avd_profile="tv_1080p"
  else
    sys_img="system-images;android-${EMULATOR_API_LEVEL};google_apis;x86_64"
    avd_profile="pixel_6"
  fi

  echo "Installing KVM emulator packages for profile=${DEVICE_PROFILE} (${sys_img})..."
  yes | sdkmanager --licenses >/dev/null 2>&1 || true
  sdkmanager "platform-tools" "emulator" "$sys_img" >/dev/null

  export ANDROID_USER_HOME="$HOME/.android"
  export ANDROID_AVD_HOME="$HOME/.android/avd"
  mkdir -p "$ANDROID_AVD_HOME"

  # Ensure adbkey/adbkey.pub exist before the emulator guest boots so adbd trusts host adb.
  adb kill-server >/dev/null 2>&1 || true
  adb start-server >/dev/null 2>&1 || true
  export ADB_VENDOR_KEYS="${ANDROID_USER_HOME}/adbkey"

  local avd_name="faserf-${DEVICE_PROFILE}-${EMULATOR_API_LEVEL}"
  local avd_path="${ANDROID_AVD_HOME}/${avd_name}.avd"
  if [ ! -f "${ANDROID_AVD_HOME}/${avd_name}.ini" ]; then
    echo "no" | avdmanager create avd --force --name "$avd_name" --package "$sys_img" --path "$avd_path" --device "$avd_profile" || \
      echo "no" | avdmanager create avd --force --name "$avd_name" --package "$sys_img" --path "$avd_path"
  fi
  if [ ! -f "${ANDROID_AVD_HOME}/${avd_name}.ini" ]; then
    echo "::warning::AVD ${avd_name}.ini missing under ${ANDROID_AVD_HOME}."
    avdmanager list avd || true
    ls -la "$ANDROID_AVD_HOME" || true
    return 1
  fi

  echo "Launching headless Android Emulator (${avd_name})..."
  nohup "$sdk/emulator/emulator" -avd "$avd_name" \
    -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect \
    -no-snapshot-load -no-snapshot-save -memory "${EMULATOR_MEMORY_MB:-3072}" -cores "${EMULATOR_CORES:-4}" \
    > .e2e-out/emulator.log 2>&1 &
  echo $! > /tmp/faserf-emulator.pid
  STARTED_EMULATOR="true"

  local ep=""
  for _ in $(seq 1 90); do
    ep="$(adb devices 2>/dev/null | awk '/^emulator-[0-9]+[[:space:]]+device$/{print $1; exit}' || true)"
    if [ -n "$ep" ]; then
      local boot_ok
      boot_ok="$(timeout 10 adb -s "$ep" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)"
      if [ "$boot_ok" = "1" ]; then
        local rel
        rel="$(timeout 10 adb -s "$ep" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r\n' || echo "$EMULATOR_API_LEVEL")"
        printf '%s\n' "$rel" > /tmp/android_ver.txt
        TARGET="$ep"
        BACKEND="kvm-emulator"
        return 0
      fi
    fi
    sleep 3
  done
  tail -n 60 .e2e-out/emulator.log || true
  return 1
}

ensure_adb
rm -f /tmp/android_ver.txt

if [ -n "$TARGET" ] && command -v adb >/dev/null 2>&1 && probe_adb "$TARGET"; then
  BACKEND="external-adb"
  echo "Connected to external Virtual Android target: $TARGET"
elif [ "$DEVICE_PROFILE" = "tv" ]; then
  if try_kvm_emulator; then
    echo "Booted KVM Android TV Emulator backend (${DEVICE_PROFILE}): $TARGET"
  else
    echo "::warning::KVM Android TV emulator unavailable for DEVICE_PROFILE=tv; refusing silent fallback to phone Redroid."
  fi
elif try_redroid; then
  echo "Booted Redroid container backend: $TARGET"
elif try_kvm_emulator; then
  echo "Booted KVM Android Emulator backend (${DEVICE_PROFILE}): $TARGET"
fi

if [ -z "$TARGET" ] || [ ! -s /tmp/android_ver.txt ]; then
  emit_output "available" "false"
  emit_output "backend" "none"
  emit_output "started_container" "$STARTED_CONTAINER"
  emit_output "started_emulator" "$STARTED_EMULATOR"
  if [ "$DEVICE_PROFILE" = "tv" ]; then
    MSG="Android TV E2E backend unavailable (external ADB unreachable and KVM android-tv emulator failed or disabled; phone Redroid is not substituted for TV)."
  else
    MSG="Android E2E backend unavailable (external ADB unreachable, Redroid unavailable, KVM emulator fallback failed or disabled)."
  fi
  echo "::warning::$MSG"
  if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
    {
      echo "### Android E2E (${DEVICE_PROFILE}): Skipped"
      echo "$MSG"
    } >> "$GITHUB_STEP_SUMMARY"
  fi
  if [ "$CONTINUE_UNAVAILABLE" != "true" ]; then
    echo "::error::$MSG"
    exit 1
  fi
  exit 0
fi

VER="$(tr -d '\r\n' < /tmp/android_ver.txt)"
ABILIST="$(timeout 10 adb -s "$TARGET" shell getprop ro.product.cpu.abilist 2>/dev/null | tr -d '\r\n' || echo unknown)"
emit_output "available" "true"
emit_output "target" "$TARGET"
emit_output "backend" "$BACKEND"
emit_output "android_version" "$VER"
emit_output "abilist" "$ABILIST"
emit_output "started_container" "$STARTED_CONTAINER"
emit_output "started_emulator" "$STARTED_EMULATOR"
echo "Connected to Android E2E target=${TARGET} backend=${BACKEND} profile=${DEVICE_PROFILE} android=${VER} abilist=${ABILIST}"

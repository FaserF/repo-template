#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Boot-time hardware auto-detection focused strictly on supported targets:
#   - Apple iMac12,2 (AMD Radeon HD 6770M/6970M OpenGL 3.3, mbpfan, b43 Wi-Fi)
#   - Intel i915 / NVIDIA hybrid laptops (e.g. Dell Precision HDMI-only)
set -euo pipefail

OUT_DIR="${TVOS_RUN_DIR:-/run/cevlon}"
OUT_ENV="${OUT_DIR}/hw.env"
DMI_FILE="${TVOS_DMI_FILE:-/sys/class/dmi/id/product_name}"
DRM_DIR="${TVOS_DRM_DIR:-/sys/class/drm}"
CONF_FILE="${TVOS_CONF_FILE:-/etc/cevlon/tv-session.conf}"

mkdir -p "$OUT_DIR"

PRODUCT_NAME=""
if [ -r "$DMI_FILE" ]; then
  PRODUCT_NAME="$(tr -d '\r\n' < "$DMI_FILE")"
fi

HDMI_ONLY="${CEVLON_HDMI_ONLY:-0}"
IMAGE_MODE="${CEVLON_IMAGE_MODE:-0}"
if [ -r "$CONF_FILE" ]; then
  # shellcheck disable=SC1090
  source "$CONF_FILE"
  HDMI_ONLY="${CEVLON_HDMI_ONLY:-$HDMI_ONLY}"
  IMAGE_MODE="${CEVLON_IMAGE_MODE:-$IMAGE_MODE}"
fi

DRIVERS=""
HAS_EDP=0
HAS_HDMI=0
if [ -d "$DRM_DIR" ]; then
  for uev in "$DRM_DIR"/card[0-9]/device/uevent; do
    [ -r "$uev" ] || continue
    drv="$(grep '^DRIVER=' "$uev" | cut -d= -f2 || true)"
    [ -n "$drv" ] && DRIVERS="${DRIVERS} ${drv}"
  done
  for conn in "$DRM_DIR"/card*-*; do
    base="$(basename "$conn")"
    case "$base" in
      *eDP*) HAS_EDP=1 ;;
      *HDMI*) HAS_HDMI=1 ;;
    esac
  done
fi

PROFILE="generic"
SKIKO_API="OPENGL"
MPV_VO="gpu"
MPV_GPU_API=""
MPV_HWDEC="auto-safe"
LIBVA_DRIVER=""
WLR_DRM_DEVICES=""

case "$PRODUCT_NAME" in
  iMac12,*)
    PROFILE="imac12_2"
    SKIKO_API="OPENGL"
    MPV_VO="gpu"
    MPV_GPU_API="opengl"
    MPV_HWDEC="no"
    # Enable low-power tuning and Apple fan control when available
    if command -v systemctl >/dev/null 2>&1; then
      systemctl start mbpfan.service 2>/dev/null || true
    fi
    for gov in /sys/devices/system/cpu/cpu*/cpufreq/scaling_governor; do
      [ -w "$gov" ] && echo "powersave" > "$gov" 2>/dev/null || true
    done
    ;;
  *)
    if printf '%s' "$DRIVERS" | grep -qw "i915" && printf '%s' "$DRIVERS" | grep -qw "nvidia"; then
      PROFILE="intel_nvidia_hdmi"
      SKIKO_API="OPENGL"
      LIBVA_DRIVER="iHD"
      MPV_HWDEC="auto-safe"
      # Pin wlroots to Intel i915 card owning HDMI connectors to avoid NVIDIA KMS conflict.
      for card in "$DRM_DIR"/card[0-9]; do
        [ -r "$card/device/uevent" ] || continue
        if grep -q '^DRIVER=i915$' "$card/device/uevent"; then
          WLR_DRM_DEVICES="/dev/dri/$(basename "$card")"
          break
        fi
      done
    elif printf '%s' "$DRIVERS" | grep -qw "i915"; then
      PROFILE="intel_generic"
      LIBVA_DRIVER="iHD"
      MPV_HWDEC="auto-safe"
    fi
    ;;
esac

if [ "$IMAGE_MODE" = "0" ] && [ "$HAS_EDP" = "1" ] && [ "$HAS_HDMI" = "1" ]; then
  HDMI_ONLY="${CEVLON_HDMI_ONLY:-1}"
fi

cat > "$OUT_ENV" <<EOF
CEVLON_HW_PROFILE=${PROFILE}
SKIKO_RENDER_API=${SKIKO_API}
LIBGL_ALWAYS_SOFTWARE=0
CEVLON_MPV_VO=${MPV_VO}
CEVLON_MPV_GPU_API=${MPV_GPU_API}
CEVLON_MPV_HWDEC=${MPV_HWDEC}
CEVLON_HDMI_ONLY=${HDMI_ONLY}
CEVLON_IMAGE_MODE=${IMAGE_MODE}
EOF

[ -n "$LIBVA_DRIVER" ] && echo "LIBVA_DRIVER_NAME=${LIBVA_DRIVER}" >> "$OUT_ENV"
[ -n "$WLR_DRM_DEVICES" ] && echo "WLR_DRM_DEVICES=${WLR_DRM_DEVICES}" >> "$OUT_ENV"

if [ -t 1 ]; then
  cat "$OUT_ENV"
fi

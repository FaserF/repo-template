#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Watches HDMI DRM connector state and starts/stops cevlon-tv.service cleanly.
# On dedicated OS images (CEVLON_IMAGE_MODE=1) this exits immediately so TV session stays always-on.
set -euo pipefail
shopt -s nullglob

CONF_FILE="/etc/cevlon/tv-session.conf"
IMAGE_MODE="${CEVLON_IMAGE_MODE:-0}"
if [ -r "$CONF_FILE" ]; then
  # shellcheck disable=SC1090
  source "$CONF_FILE" || true
  IMAGE_MODE="${CEVLON_IMAGE_MODE:-$IMAGE_MODE}"
fi

if [ "$IMAGE_MODE" = "1" ]; then
  systemctl start cevlon-tv.service || true
  exit 0
fi

check_hdmi() {
  local connected=0
  for st in /sys/class/drm/card*-HDMI-*/status; do
    [ -r "$st" ] || continue
    if [ "$(cat "$st" 2>/dev/null || echo disconnected)" = "connected" ]; then
      connected=1
      break
    fi
  done
  if [ "$connected" = "1" ]; then
    systemctl is-active --quiet cevlon-tv.service || systemctl start cevlon-tv.service || true
  else
    if systemctl is-active --quiet cevlon-tv.service; then
      systemctl stop cevlon-tv.service || true
    fi
  fi
  return 0
}

if [ "${CEVLON_HDMI_ONCE:-0}" = "1" ]; then
  check_hdmi
  exit 0
fi

check_hdmi
while sleep 5; do
  check_hdmi
done

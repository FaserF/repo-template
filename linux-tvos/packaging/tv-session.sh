#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Wayland kiosk TV OS session launcher (shared identically by OS Image & manual .deb installs).
set -euo pipefail

APP_BIN="${TVOS_APP_BIN:-/usr/bin/cevlon-launcher}"
HW_DETECT="${TVOS_HW_DETECT:-/usr/local/bin/cevlon-hw-detect}"
HW_ENV="/run/cevlon/hw.env"
EXTRA_ARGS=("$@")

export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}"
mkdir -p "$XDG_RUNTIME_DIR"
chmod 700 "$XDG_RUNTIME_DIR" 2>/dev/null || true

export XDG_SESSION_TYPE=wayland
export QT_QPA_PLATFORM=wayland
export MOZ_ENABLE_WAYLAND=1
export _JAVA_AWT_WM_NONREPARENTING=1
export WLR_RENDERER_ALLOW_SOFTWARE=1

if [ -x "$HW_DETECT" ]; then
  "$HW_DETECT" >/dev/null 2>&1 || true
fi
if [ -r "$HW_ENV" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$HW_ENV"
  set +a
fi

# Start PipeWire audio daemon if user manager isn't running yet.
if command -v pipewire >/dev/null 2>&1 && ! pgrep -u "$(id -u)" -x pipewire >/dev/null 2>&1; then
  pipewire >/dev/null 2>&1 &
  sleep 0.4
  command -v wireplumber >/dev/null 2>&1 && wireplumber >/dev/null 2>&1 &
fi

# Build inner startup command enforcing HDMI-only output when configured.
INNER_SCRIPT="$(mktemp /tmp/cevlon-inner.XXXXXX.sh)"
trap 'rm -f "$INNER_SCRIPT"' EXIT
cat > "$INNER_SCRIPT" <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
if [ "${CEVLON_HDMI_ONLY:-0}" = "1" ] && command -v wlr-randr >/dev/null 2>&1; then
  OUTPUTS="$(wlr-randr 2>/dev/null || true)"
  if printf '%s' "$OUTPUTS" | grep -qi 'HDMI'; then
    while read -r name _; do
      case "$name" in
        eDP*|LVDS*) wlr-randr --output "$name" --off 2>/dev/null || true ;;
        HDMI*) wlr-randr --output "$name" --on 2>/dev/null || true ;;
      esac
    done < <(printf '%s\n' "$OUTPUTS" | grep -E '^[A-Za-z0-9-]+ ' || true)
  fi
fi

# Prefer connected HDMI audio sink automatically.
if command -v wpctl >/dev/null 2>&1; then
  HDMI_ID="$(wpctl status 2>/dev/null | awk '/Sinks:/{s=1;next} /Sources:|Filters:|Streams:/{s=0} s && /HDMI|DisplayPort/{match($0, /[0-9]+\./); if(RSTART){print substr($0, RSTART, RLENGTH-1); exit}}' || true)"
  [ -n "$HDMI_ID" ] && wpctl set-default "$HDMI_ID" 2>/dev/null || true
fi

# Keep Bluetooth adapter powered for instant remote/keyboard reconnect.
if command -v bluetoothctl >/dev/null 2>&1; then
  bluetoothctl power on >/dev/null 2>&1 || true
fi

BOOTSTRAP_ARG=""
[ -r /etc/cevlon/bootstrap.json ] && BOOTSTRAP_ARG="--bootstrap=/etc/cevlon/bootstrap.json"

exec "$TVOS_APP_BIN" --tv-os --fullscreen $BOOTSTRAP_ARG "$@"
EOF
chmod +x "$INNER_SCRIPT"

export TVOS_APP_BIN="$APP_BIN"

if command -v systemd-inhibit >/dev/null 2>&1; then
  exec systemd-inhibit \
    --what=idle:sleep:handle-lid-switch \
    --who="Cevlon TV OS" \
    --why="Active HDMI TV session" \
    cage -s -- "$INNER_SCRIPT" "${EXTRA_ARGS[@]}"
else
  exec cage -s -- "$INNER_SCRIPT" "${EXTRA_ARGS[@]}"
fi

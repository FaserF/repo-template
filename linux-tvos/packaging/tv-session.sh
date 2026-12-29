#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Wayland kiosk TV OS session launcher (shared identically by OS Image & manual .deb installs).
set -euo pipefail

APP_BIN="${TVOS_APP_BIN:-/usr/bin/cevlon-launcher}"
HW_DETECT="${TVOS_HW_DETECT:-/usr/local/bin/cevlon-hw-detect}"
LOG_LIB="${TVOS_LOG_LIB:-/usr/local/lib/cevlon/cevlon-log.sh}"
HW_ENV="/run/cevlon/hw.env"
EXTRA_ARGS=("$@")

export CEVLON_LOG_COMPONENT="tv-session"
if [ -r "$LOG_LIB" ]; then
  # shellcheck disable=SC1090
  source "$LOG_LIB"
else
  cevlon_log_info()  { printf '%s [cevlon][INFO][tv-session] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*"; }
  cevlon_log_warn()  { printf '%s [cevlon][WARN][tv-session] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*" >&2; }
  cevlon_log_error() { printf '%s [cevlon][ERROR][tv-session] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*" >&2; }
  cevlon_select_seat_backend() {
    if [ -n "${LIBSEAT_BACKEND:-}" ]; then printf '%s' "$LIBSEAT_BACKEND"
    elif [ -S /run/seatd.sock ]; then printf 'seatd'
    elif [ -d /run/systemd/seats ] && [ -n "$(ls -A /run/systemd/seats 2>/dev/null || true)" ]; then printf 'logind'
    elif (exec 3<>/dev/tty0) 2>/dev/null; then printf 'builtin'
    else printf 'noop'; fi
  }
fi

export XDG_RUNTIME_DIR="${XDG_RUNTIME_DIR:-/run/user/$(id -u)}"
mkdir -p "$XDG_RUNTIME_DIR"
chmod 700 "$XDG_RUNTIME_DIR" 2>/dev/null || true

export XDG_SESSION_TYPE=wayland
export QT_QPA_PLATFORM=wayland
export MOZ_ENABLE_WAYLAND=1
export _JAVA_AWT_WM_NONREPARENTING=1
export WLR_RENDERER_ALLOW_SOFTWARE=1

if [ -x "$HW_DETECT" ]; then
  "$HW_DETECT" >/dev/null 2>&1 || cevlon_log_warn "hw-detect exited non-zero"
fi
if [ -r "$HW_ENV" ]; then
  set -a
  # shellcheck disable=SC1090
  source "$HW_ENV"
  set +a
fi

for conn in /sys/class/drm/card*-HDMI-*/status; do
  [ -r "$conn" ] || continue
  cevlon_log_info "DRM $(basename "$(dirname "$conn")"): $(cat "$conn")"
done

LIBSEAT_BACKEND="$(cevlon_select_seat_backend)"
export LIBSEAT_BACKEND
if [ "$LIBSEAT_BACKEND" = "noop" ]; then
  export WLR_LIBINPUT_NO_DEVICES="${WLR_LIBINPUT_NO_DEVICES:-1}"
  if [ -e /dev/dri/card0 ]; then
    export WLR_DRM_DEVICES="${WLR_DRM_DEVICES:-/dev/dri/card0}"
    export WLR_BACKENDS="${WLR_BACKENDS:-drm}"
  else
    export WLR_BACKENDS="${WLR_BACKENDS:-headless}"
  fi
fi
cevlon_log_info "starting session (seat=${LIBSEAT_BACKEND}, backends=${WLR_BACKENDS:-auto}, drm=${WLR_DRM_DEVICES:-auto}, hdmi_only=${CEVLON_HDMI_ONLY:-0})"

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
CAST_ONLY_ARG=""
[ "${CEVLON_CAST_ONLY:-0}" = "1" ] && CAST_ONLY_ARG="--cast-only"

exec "$TVOS_APP_BIN" --tv-os --fullscreen $BOOTSTRAP_ARG $CAST_ONLY_ARG "$@"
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

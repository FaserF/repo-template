#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Universal 1-line Linux installer for Cevlon TV OS packages (Debian 13 / Ubuntu).
set -euo pipefail

MODE="hdmi-only"
APT_URL="${CEVLON_APT_URL:-https://faserf.github.io/cevlon/apt}"
RELEASE_REPO="${CEVLON_RELEASE_REPO:-FaserF/cevlon}"
LOCAL_DEBS=""

for arg in "$@"; do
  case "$arg" in
    --hdmi-only) MODE="hdmi-only" ;;
    --always-on) MODE="always-on" ;;
    --desktop-only) MODE="desktop-only" ;;
    --local-debs=*) LOCAL_DEBS="${arg#*=}" ;;
    --help|-h)
      echo "Usage: install-linux.sh [--hdmi-only|--always-on|--desktop-only] [--local-debs=DIR]"
      exit 0
      ;;
  esac
done

if [ "$(id -u)" -ne 0 ]; then
  echo "Please run as root (sudo)." >&2
  exit 1
fi

export DEBIAN_FRONTEND=noninteractive
apt-get update -qq

if [ -n "$LOCAL_DEBS" ] && [ -d "$LOCAL_DEBS" ]; then
  echo "Installing local .deb packages from $LOCAL_DEBS ..."
  if [ "$MODE" = "desktop-only" ]; then
    apt-get install -y "$LOCAL_DEBS"/cevlon-launcher_*.deb
  else
    apt-get install -y "$LOCAL_DEBS"/cevlon-launcher_*.deb "$LOCAL_DEBS"/cevlon-tv-session_*.deb
  fi
else
  # Configure APT repository when reachable, otherwise download latest stable release .debs.
  if curl -fsSLI "${APT_URL}/dists/stable/Release" >/dev/null 2>&1; then
    cat > /etc/apt/sources.list.d/cevlon.list <<EOF
deb [trusted=yes arch=amd64] ${APT_URL} stable main
EOF
    apt-get update -qq
    if [ "$MODE" = "desktop-only" ]; then
      apt-get install -y cevlon-launcher
    else
      apt-get install -y cevlon-launcher cevlon-tv-session
    fi
  else
    TMP="$(mktemp -d)"
    trap 'rm -rf "$TMP"' EXIT
    TAG="$(curl -fsSL "https://api.github.com/repos/${RELEASE_REPO}/releases/latest" | python3 -c 'import json,sys; print(json.load(sys.stdin)["tag_name"])')"
    BASE="https://github.com/${RELEASE_REPO}/releases/download/${TAG}"
    VER="${TAG#v}"
    curl -fsSL -o "$TMP/cevlon-launcher_${VER}_amd64.deb" "${BASE}/cevlon-launcher_${VER}_amd64.deb"
    if [ "$MODE" != "desktop-only" ]; then
      curl -fsSL -o "$TMP/cevlon-tv-session_${VER}_amd64.deb" "${BASE}/cevlon-tv-session_${VER}_amd64.deb"
    fi
    apt-get install -y "$TMP"/*.deb
  fi
fi

if [ "$MODE" != "desktop-only" ] && [ -d /etc/cevlon ]; then
  if [ "$MODE" = "always-on" ]; then
    cat > /etc/cevlon/tv-session.conf <<'EOF'
CEVLON_IMAGE_MODE=1
CEVLON_HDMI_ONLY=0
EOF
    systemctl enable --now cevlon-tv.service || true
  else
    cat > /etc/cevlon/tv-session.conf <<'EOF'
CEVLON_IMAGE_MODE=0
CEVLON_HDMI_ONLY=1
EOF
    systemctl enable --now cevlon-hdmi-watch.service || true
  fi
fi

echo "Cevlon TV OS installation complete (mode=$MODE)."

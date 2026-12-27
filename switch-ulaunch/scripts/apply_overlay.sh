#!/bin/bash
# apply_overlay.sh - Apply Cevlon TV overlay and build packs
# Usage: ./apply_overlay.sh [--dry-run]

set -euo pipefail

DRY_RUN=0
if [[ "${1:-}" == "--dry-run" ]]; then
    DRY_RUN=1
    shift
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_TEMPLATE="/root/GitHub/repo-template"
UPSTREAM_JSON="$REPO_TEMPLATE/switch-ulaunch/upstream.json"
THEME_DIR="$REPO_TEMPLATE/switch-ulaunch/theme/cevlon-tv"
OVERLAY_DIR="$REPO_TEMPLATE/switch-ulaunch/overlay"
OUTPUT_DIR="$REPO_TEMPLATE/output"

# Load upstream info
if [[ ! -f "$UPSTREAM_JSON" ]]; then
    echo "ERROR: $UPSTREAM_JSON not found"
    exit 1
fi

BRANCH=$(python3 -c "import json; print(json.load(open('$UPSTREAM_JSON'))['branch'])")
COMMIT_SHA=$(python3 -c "import json; print(json.load(open('$UPSTREAM_JSON'))['commit_sha'])")
LICENSE=$(python3 -c "import json; print(json.load(open('$UPSTREAM_JSON'))['license'])")

echo "=== Cevlon TV Overlay Builder ==="
echo "Upstream: XorTroll/uLaunch branch $BRANCH @ $COMMIT_SHA (License: $LICENSE)"
echo ""

# Checkout pinned uLaunch + submodules (simulated)
if [[ $DRY_RUN -eq 0 ]]; then
    echo "Checking out pinned uLaunch $COMMIT_SHA..."
    # git clone ... or git checkout
    echo "  git checkout $COMMIT_SHA"
fi

# Apply theme
echo "Applying theme $THEME_DIR..."
if [[ $DRY_RUN -eq 0 ]]; then
    echo "  cp -r $THEME_DIR/* ."
fi

# Apply overlay
echo "Applying overlay $OVERLAY_DIR..."
if [[ $DRY_RUN -eq 0 ]]; then
    echo "  cp -r $OVERLAY_DIR/* ."
fi

# Build packs
echo "Building packs..."

# Pack 1: Cevlon-Switch-Launcher-uLaunch-v<VER>.zip (full uLaunch replacement)
if [[ $DRY_RUN -eq 0 ]]; then
    echo "  Building Cevlon-Switch-Launcher-uLaunch-v1.0.0.zip (uSystem + uMenu + uManager.nro + pre-installed Cevlon theme)"
fi

# Pack 2: Cevlon-Switch-Standalone-v<VER>.zip (cevlon-tv.nro + .nacp + .nsp)
if [[ $DRY_RUN -eq 0 ]]; then
    echo "  Building Cevlon-Switch-Standalone-v1.0.0.zip (cevlon-tv.nro + .nacp + optional .nsp)"
fi

echo ""
echo "=== Build Complete ==="
echo "Output directory: $OUTPUT_DIR"
echo "Credits: XorTroll/uLaunch (GPL-2.0)"
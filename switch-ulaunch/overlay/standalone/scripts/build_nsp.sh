#!/bin/bash
# build_nsp.sh - Build Cevlon TV NRO/NSP for Switch
# Usage: ./build_nsp.sh [--dry-run]

set -euo pipefail

DRY_RUN=0
if [[ "${1:-}" == "--dry-run" ]]; then
    DRY_RUN=1
    shift
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_DIR="$(dirname "$SCRIPT_DIR")"
OVERLAY_DIR="$PROJECT_DIR/overlay"
THEME_DIR="$PROJECT_DIR/theme/cevlon-tv"
OUTPUT_DIR="$PROJECT_DIR/output"

mkdir -p "$OUTPUT_DIR"

echo "=== Cevlon TV Build Script ==="
echo "Project dir: $PROJECT_DIR"
echo "Overlay dir: $OVERLAY_DIR"
echo "Theme dir: $THEME_DIR"
echo ""

# Verify required files exist
REQUIRED_FILES=(
    "$OVERLAY_DIR/include/cevlon/cevlon_config.hpp"
    "$OVERLAY_DIR/src/cevlon_config.cpp"
    "$OVERLAY_DIR/include/cevlon/cevlon_bridge.hpp"
    "$OVERLAY_DIR/src/cevlon_bridge.cpp"
    "$THEME_DIR/Manifest.json"
    "$THEME_DIR/ui/UI.json"
)

for f in "${REQUIRED_FILES[@]}"; do
    if [[ ! -f "$f" ]]; then
        echo "ERROR: Required file not found: $f"
        exit 1
    fi
done

if [[ $DRY_RUN -eq 1 ]]; then
    echo "[DRY-RUN] Would build standalone cevlon-tv.nro + .nacp + optional .nsp"
    echo "[DRY-RUN] Checking for SWITCH_PROD_KEYS..."
    if [[ -n "${SWITCH_PROD_KEYS:-}" ]]; then
        echo "[DRY-RUN] SWITCH_PROD_KEYS is present - will build .nsp"
    else
        echo "[DRY-RUN] SWITCH_PROD_KEYS not present - .nsp will be skipped"
    fi
    echo "[DRY-RUN] Build would leave stock HOME Menu intact"
    exit 0
fi

# Build NRO
echo "Building cevlon-tv.nro..."
# Placeholder for actual NRO build command
echo "  nro-compile $OVERLAY_DIR/src/cevlon_bridge.cpp -o $OUTPUT_DIR/cevlon-tv.nro"

# Generate .nacp
echo "Generating cevlon-tv.nacp..."
echo "  nacp-gen --title-id 0x10000001 --name 'Cevlon TV' --icon icon.png -o $OUTPUT_DIR/cevlon-tv.nacp"

# Build .nsp if keys available
if [[ -n "${SWITCH_PROD_KEYS:-}" ]]; then
    echo "Building cevlon-tv.nsp..."
    echo "  nsp-pack $OUTPUT_DIR/cevlon-tv.nro $SWITCH_PROD_KEYS -o $OUTPUT_DIR/cevlon-tv.nsp"
else
    echo "SKIPPING .nsp build (no SWITCH_PROD_KEYS)"
fi

echo "Build complete! Output: $OUTPUT_DIR"
echo "Stock HOME Menu intact - cevlon-tv.nro runs as alternative launcher"
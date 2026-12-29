#!/usr/bin/env bash
# build_nsp.sh - Pack cevlon-tv.nro into an optional installable NSP via hacBrewPack.
# Usage: ./build_nsp.sh [--dry-run] [--nro PATH] [--nacp PATH] [--out-dir DIR]
set -euo pipefail

DRY_RUN=0
NRO_PATH=""
NACP_PATH=""
OUT_DIR=""
TITLE_ID="${CEVLON_SWITCH_TITLE_ID:-0100CE7100001000}"

while [[ $# -gt 0 ]]; do
    case "$1" in
        --dry-run) DRY_RUN=1; shift ;;
        --nro) NRO_PATH="$2"; shift 2 ;;
        --nacp) NACP_PATH="$2"; shift 2 ;;
        --out-dir) OUT_DIR="$2"; shift 2 ;;
        *) echo "Unknown argument: $1" >&2; exit 1 ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
OUT_DIR="${OUT_DIR:-$(dirname "$SCRIPT_DIR")/output}"
NRO_PATH="${NRO_PATH:-$OUT_DIR/cevlon-tv.nro}"
NACP_PATH="${NACP_PATH:-$OUT_DIR/cevlon-tv.nacp}"

echo "=== Cevlon TV NSP Packer ==="
echo "Title ID: $TITLE_ID"
echo "NRO:      $NRO_PATH"
echo "Output:   $OUT_DIR"

if [[ $DRY_RUN -eq 1 ]]; then
    echo "[DRY-RUN] Would pack $NRO_PATH -> $OUT_DIR/cevlon-tv.nsp when SWITCH_PROD_KEYS & hacbrewpack are present."
    exit 0
fi

if [[ -z "${SWITCH_PROD_KEYS:-}" ]]; then
    echo "SKIPPING .nsp build (SWITCH_PROD_KEYS secret not configured)."
    exit 0
fi

if [[ ! -f "$NRO_PATH" ]]; then
    echo "ERROR: NRO not found at $NRO_PATH" >&2
    exit 1
fi

if ! command -v hacbrewpack >/dev/null 2>&1; then
    echo "SKIPPING .nsp build (hacbrewpack binary not found in PATH)."
    exit 0
fi

mkdir -p "$OUT_DIR"
WORK_TMP="$(mktemp -d)"
trap 'rm -rf "$WORK_TMP"' EXIT

KEYS_FILE="$WORK_TMP/prod.keys"
if [[ -f "$SWITCH_PROD_KEYS" ]]; then
    cp "$SWITCH_PROD_KEYS" "$KEYS_FILE"
else
    printf '%s\n' "$SWITCH_PROD_KEYS" > "$KEYS_FILE"
fi
chmod 600 "$KEYS_FILE"

mkdir -p "$WORK_TMP/control" "$WORK_TMP/exefs" "$WORK_TMP/romfs" "$WORK_TMP/nsp"
[[ -f "$NACP_PATH" ]] && cp "$NACP_PATH" "$WORK_TMP/control/control.nacp"
cp "$NRO_PATH" "$WORK_TMP/romfs/cevlon-tv.nro"

hacbrewpack \
    -k "$KEYS_FILE" \
    --titleid "$TITLE_ID" \
    --titlename "Cevlon TV" \
    --titlepublisher "FaserF" \
    --controldir "$WORK_TMP/control" \
    --romfsdir "$WORK_TMP/romfs" \
    --exefsdir "$WORK_TMP/exefs" \
    --nspdir "$WORK_TMP/nsp" \
    --nologo

BUILT_NSP="$(find "$WORK_TMP/nsp" -maxdepth 1 -name '*.nsp' | head -n 1 || true)"
if [[ -z "$BUILT_NSP" ]]; then
    echo "ERROR: hacbrewpack did not emit an .nsp file" >&2
    exit 1
fi
cp "$BUILT_NSP" "$OUT_DIR/cevlon-tv.nsp"
echo "Built installable NSP: $OUT_DIR/cevlon-tv.nsp"

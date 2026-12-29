#!/usr/bin/env bash
# build_nsp.sh - Pack an installable, signed Cevlon TV NRO-forwarder NSP via
# switchbrew/nx-hbloader (ISC) + rlaphoenix/hacBrewPack (GPL-2.0).
# Usage: ./build_nsp.sh [--dry-run] [--nro PATH] [--nacp PATH] [--icon PATH]
#                       [--version VER] [--upstream-json PATH] [--out-dir DIR]
set -euo pipefail

DRY_RUN=0
NRO_PATH=""
NACP_PATH=""
ICON_PATH=""
APP_VERSION="${APP_VERSION:-}"
UPSTREAM_JSON=""
OUT_DIR=""
TITLE_ID="${CEVLON_SWITCH_TITLE_ID:-0100CE7100001000}"

while [[ $# -gt 0 ]]; do
    case "$1" in
        --dry-run) DRY_RUN=1; shift ;;
        --nro) NRO_PATH="$2"; shift 2 ;;
        --nacp) NACP_PATH="$2"; shift 2 ;;
        --icon) ICON_PATH="$2"; shift 2 ;;
        --version) APP_VERSION="${2#v}"; shift 2 ;;
        --upstream-json) UPSTREAM_JSON="$2"; shift 2 ;;
        --out-dir) OUT_DIR="$2"; shift 2 ;;
        *) echo "Unknown argument: $1" >&2; exit 1 ;;
    esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SWITCH_ROOT="$(cd "$SCRIPT_DIR/../../.." && pwd)"
UPSTREAM_JSON="${UPSTREAM_JSON:-$SWITCH_ROOT/upstream.json}"
OUT_DIR="${OUT_DIR:-$(dirname "$SCRIPT_DIR")/output}"
NRO_PATH="${NRO_PATH:-$OUT_DIR/cevlon-tv.nro}"
NACP_PATH="${NACP_PATH:-$OUT_DIR/cevlon-tv.nacp}"
ICON_PATH="${ICON_PATH:-$SWITCH_ROOT/app/icon.jpg}"

echo "=== Cevlon TV Forwarder NSP Packer ==="
echo "Title ID: $TITLE_ID"
echo "NRO:      $NRO_PATH"
echo "Output:   $OUT_DIR"

if [[ $DRY_RUN -eq 1 ]]; then
    echo "[DRY-RUN] Would build nx-hbloader forwarder ExeFS and pack NSP via hacBrewPack when SWITCH_PROD_KEYS is set."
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

if [[ ! -f "$NACP_PATH" ]]; then
    echo "ERROR: NACP not found at $NACP_PATH" >&2
    exit 1
fi

if [[ ! -f "$UPSTREAM_JSON" ]]; then
    echo "ERROR: upstream.json not found at $UPSTREAM_JSON" >&2
    exit 1
fi

DEVKITPRO_DIR="${DEVKITPRO:-/opt/devkitpro}"
if [[ ! -d "$DEVKITPRO_DIR/libnx" || ! -x "$DEVKITPRO_DIR/devkitA64/bin/aarch64-none-elf-gcc" ]]; then
    echo "ERROR: devkitA64/libnx not found at $DEVKITPRO_DIR" >&2
    exit 1
fi
export DEVKITPRO="$DEVKITPRO_DIR"
export DEVKITARM="$DEVKITPRO/devkitARM"
export DEVKITA64="$DEVKITPRO/devkitA64"
export PATH="$DEVKITPRO/tools/bin:$DEVKITA64/bin:$PATH"

mkdir -p "$OUT_DIR"
WORK_TMP="$(mktemp -d)"
trap 'rm -rf "$WORK_TMP"' EXIT

# 1. Materialize prod.keys (supports file path, raw text, or base64 payload) with strict perms
KEYS_FILE="$WORK_TMP/prod.keys"
if [[ -f "$SWITCH_PROD_KEYS" ]]; then
    cp "$SWITCH_PROD_KEYS" "$KEYS_FILE"
else
    python3 - "$KEYS_FILE" <<'PY'
import base64
import os
import pathlib
import sys

out_path = pathlib.Path(sys.argv[1])
raw = os.environ.get("SWITCH_PROD_KEYS", "")
if "header_key" in raw:
    content = raw
else:
    compact = "".join(raw.split())
    try:
        decoded = base64.b64decode(compact, validate=False).decode("utf-8")
    except Exception as exc:
        raise SystemExit(f"ERROR: failed to decode base64 SWITCH_PROD_KEYS ({type(exc).__name__})") from exc
    content = decoded
out_path.write_text(content.rstrip("\n") + "\n", encoding="utf-8")
PY
fi
chmod 600 "$KEYS_FILE"

if ! grep -qE '^[[:space:]]*header_key[[:space:]]*=' "$KEYS_FILE"; then
    echo "ERROR: prod.keys validation failed (missing header_key entry)." >&2
    exit 1
fi

read_upstream() {
    python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))[sys.argv[2]])" "$UPSTREAM_JSON" "$1"
}

HACBREWPACK_REPO="$(read_upstream hacbrewpack_repo)"
HACBREWPACK_SHA="$(read_upstream hacbrewpack_sha)"
HBLOADER_REPO="$(read_upstream hbloader_repo)"
HBLOADER_SHA="$(read_upstream hbloader_sha)"

# 2. Resolve or build host hacbrewpack binary
if command -v hacbrewpack >/dev/null 2>&1; then
    HACBREWPACK_BIN="$(command -v hacbrewpack)"
else
    if ! command -v gcc >/dev/null 2>&1 || ! command -v make >/dev/null 2>&1; then
        if command -v apt-get >/dev/null 2>&1; then
            echo "Installing host gcc/make to compile hacBrewPack..."
            apt-get update -qq
            DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends gcc make libc6-dev
        else
            echo "ERROR: host gcc/make required to compile hacBrewPack." >&2
            exit 1
        fi
    fi
    echo "Fetching & building ${HACBREWPACK_REPO} @ ${HACBREWPACK_SHA}..."
    HBP_DIR="$WORK_TMP/hacbrewpack"
    mkdir -p "$HBP_DIR"
    curl -fsSL "https://github.com/${HACBREWPACK_REPO}/archive/${HACBREWPACK_SHA}.tar.gz" \
        | tar -xz --strip-components=1 -C "$HBP_DIR"
    cp "$HBP_DIR/config.mk.template" "$HBP_DIR/config.mk"
    make -C "$HBP_DIR" -j"$(nproc)"
    HACBREWPACK_BIN="$HBP_DIR/hacbrewpack"
fi

# 3. Fetch, patch & compile switchbrew/nx-hbloader targeting Cevlon TV NRO
echo "Fetching & building ${HBLOADER_REPO} @ ${HBLOADER_SHA}..."
HBL_DIR="$WORK_TMP/nx-hbloader"
mkdir -p "$HBL_DIR"
curl -fsSL "https://github.com/${HBLOADER_REPO}/archive/${HBLOADER_SHA}.tar.gz" \
    | tar -xz --strip-components=1 -C "$HBL_DIR"

python3 - "$HBL_DIR/source/main.c" <<'PY'
import pathlib
import sys

src_path = pathlib.Path(sys.argv[1])
text = src_path.read_text(encoding="utf-8")
old = '#define DEFAULT_NRO "sdmc:/hbmenu.nro"'
new = '#define DEFAULT_NRO "sdmc:/switch/cevlon-tv/cevlon-tv.nro"'
if old not in text:
    raise SystemExit("ERROR: DEFAULT_NRO macro not found in nx-hbloader source/main.c")
src_path.write_text(text.replace(old, new, 1), encoding="utf-8")
PY

make -C "$HBL_DIR" RELEASE=1

HBL_NSO="$HBL_DIR/build/hbl.nso"
HBL_NPDM="$HBL_DIR/build/hbl.npdm"
[[ -f "$HBL_NSO" ]] || HBL_NSO="$(find "$HBL_DIR" -maxdepth 3 -name '*.nso' | head -n 1 || true)"
[[ -f "$HBL_NPDM" ]] || HBL_NPDM="$(find "$HBL_DIR" -maxdepth 3 -name '*.npdm' | head -n 1 || true)"

if [[ ! -f "$HBL_NSO" || ! -f "$HBL_NPDM" ]]; then
    echo "ERROR: nx-hbloader did not produce both .nso and .npdm artifacts." >&2
    exit 1
fi

# 4. Assemble ExeFS & Control directories and pack signed NSP
mkdir -p "$WORK_TMP/exefs" "$WORK_TMP/control" "$WORK_TMP/nsp" \
         "$WORK_TMP/nca" "$WORK_TMP/temp" "$WORK_TMP/backup"
cp "$HBL_NSO" "$WORK_TMP/exefs/main"
cp "$HBL_NPDM" "$WORK_TMP/exefs/main.npdm"
cp "$NACP_PATH" "$WORK_TMP/control/control.nacp"

if [[ -f "$ICON_PATH" ]]; then
    cp "$ICON_PATH" "$WORK_TMP/control/icon_AmericanEnglish.dat"
elif [[ -f "$DEVKITPRO/libnx/default_icon.jpg" ]]; then
    cp "$DEVKITPRO/libnx/default_icon.jpg" "$WORK_TMP/control/icon_AmericanEnglish.dat"
else
    echo "ERROR: no icon.jpg available for NSP control directory." >&2
    exit 1
fi

"$HACBREWPACK_BIN" \
    -k "$KEYS_FILE" \
    --titleid "$TITLE_ID" \
    --titlename "Cevlon TV" \
    --titlepublisher "FaserF" \
    --exefsdir "$WORK_TMP/exefs" \
    --controldir "$WORK_TMP/control" \
    --noromfs \
    --nologo \
    --nspdir "$WORK_TMP/nsp" \
    --ncadir "$WORK_TMP/nca" \
    --tempdir "$WORK_TMP/temp" \
    --backupdir "$WORK_TMP/backup"

BUILT_NSP="$(find "$WORK_TMP/nsp" -maxdepth 1 -name '*.nsp' | head -n 1 || true)"
if [[ -z "$BUILT_NSP" ]]; then
    echo "ERROR: hacbrewpack did not emit an .nsp file" >&2
    exit 1
fi

if [[ -n "$APP_VERSION" ]]; then
    cp "$BUILT_NSP" "$OUT_DIR/cevlon-tv-v${APP_VERSION}.nsp"
    echo "Built installable NSP: $OUT_DIR/cevlon-tv-v${APP_VERSION}.nsp"
fi
cp "$BUILT_NSP" "$OUT_DIR/cevlon-tv.nsp"
echo "Built installable NSP: $OUT_DIR/cevlon-tv.nsp"

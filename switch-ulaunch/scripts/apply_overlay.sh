#!/usr/bin/env bash
# apply_overlay.sh - Build Cevlon TV Switch bundle:
#   - Standalone TV App (cevlon-tv.nro + .nacp + optional signed .nsp)
#   - Background MQTT Sysmodule (00FF000043455601)
#   - Background Audio Sysmodule (00FF000043455602)
#   - In-Game HUD Overlay (cevlon-hud.ovl)
#   - Optional uLaunch Home Menu Replacement Pack (disabled by default)
set -euo pipefail

DRY_RUN=0
if [[ "${1:-}" == "--dry-run" ]]; then
    DRY_RUN=1
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SWITCH_DIR="$(dirname "$SCRIPT_DIR")"
REPO_TEMPLATE_ROOT="$(dirname "$SWITCH_DIR")"
UPSTREAM_JSON="$SWITCH_DIR/upstream.json"
TOKENS_JSON="$SWITCH_DIR/tokens/tv-tonal-glass.json"

APP_VERSION="${APP_VERSION:-1.0.0}"
APP_VERSION="${APP_VERSION#v}"
THEME_OVERRIDE_DIR="${THEME_OVERRIDE_DIR:-}"
TARGET_DIR="${TARGET_DIR:-}"
OUT_DIR="${OUT_DIR:-$SWITCH_DIR/output}"

BRANCH="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['branch'])" "$UPSTREAM_JSON")"
COMMIT_SHA="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['commit_sha'])" "$UPSTREAM_JSON")"
LICENSE="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['license'])" "$UPSTREAM_JSON")"
ULAUNCH_ZIP_URL="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['release_asset_url'])" "$UPSTREAM_JSON")"
ULAUNCH_TAG="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['release_tag'])" "$UPSTREAM_JSON")"
LIBTESLA_REPO="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['libtesla_repo'])" "$UPSTREAM_JSON")"
LIBTESLA_SHA="$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['libtesla_sha'])" "$UPSTREAM_JSON")"

echo "=== Cevlon TV Switch Release Builder (v${APP_VERSION}) ==="
echo "Upstream: XorTroll/uLaunch v${ULAUNCH_TAG} branch $BRANCH @ $COMMIT_SHA (License: $LICENSE)"
echo "Overlay:  ${LIBTESLA_REPO} @ ${LIBTESLA_SHA}"
echo "Output:   $OUT_DIR"

if [[ $DRY_RUN -eq 1 ]]; then
    echo "[DRY-RUN] Would sync design tokens and build Standalone + Sysmodules + Overlay + uLaunch packs."
    exit 0
fi

mkdir -p "$OUT_DIR"
WORK_TMP="$(mktemp -d)"
trap 'rm -rf "$WORK_TMP"' EXIT

# 1. Sync TV_TONAL_GLASS design tokens into C++ header and uLaunch theme pack
BRAND_ARGS=()
if [[ -n "$THEME_OVERRIDE_DIR" && -f "$THEME_OVERRIDE_DIR/brand-theme.json" ]]; then
    BRAND_ARGS=(--brand-override "$THEME_OVERRIDE_DIR/brand-theme.json")
fi

ULAUNCH_STAGE="$WORK_TMP/ulaunch-pack"
mkdir -p "$ULAUNCH_STAGE/ulaunch/themes/cevlon-tv" "$ULAUNCH_STAGE/config/cevlon" \
         "$ULAUNCH_STAGE/atmosphere/contents/0100000000001000"

python3 "$SWITCH_DIR/scripts/sync_design_tokens.py" \
    --tokens "$TOKENS_JSON" \
    --out-header "$SWITCH_DIR/common/include/cevlon_theme_tokens.hpp" \
    --out-theme-dir "$ULAUNCH_STAGE/ulaunch/themes/cevlon-tv" \
    --version "$APP_VERSION" \
    "${BRAND_ARGS[@]}"

cp "$UPSTREAM_JSON" "$ULAUNCH_STAGE/config/cevlon/ulaunch-upstream.json"
[[ -n "$THEME_OVERRIDE_DIR" && -f "$THEME_OVERRIDE_DIR/README.md" ]] && cp "$THEME_OVERRIDE_DIR/README.md" "$ULAUNCH_STAGE/README-SWITCH.md"
[[ -n "$TARGET_DIR" && -f "$TARGET_DIR/THIRD_PARTY_NOTICES.md" ]] && cp "$TARGET_DIR/THIRD_PARTY_NOTICES.md" "$ULAUNCH_STAGE/THIRD_PARTY_NOTICES.md"

echo "Downloading pinned XorTroll/uLaunch v${ULAUNCH_TAG}..."
curl -fsSL -o "$WORK_TMP/ulaunch-upstream.zip" "$ULAUNCH_ZIP_URL"
python3 - "$WORK_TMP/ulaunch-upstream.zip" "$ULAUNCH_STAGE" <<'PY'
import pathlib, sys, zipfile
zip_path, stage_dir = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
found_exefs = False
with zipfile.ZipFile(zip_path, "r") as zf:
    for info in zf.infolist():
        if info.is_dir():
            continue
        name = info.filename.lstrip("/")
        if name == "atmosphere/contents/0100000000001000/exefs.nsp":
            dst = stage_dir / "atmosphere/contents/0100000000001000/exefs.nsp.disabled"
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_bytes(zf.read(info))
            found_exefs = True
        elif name.startswith(("ulaunch/bin/", "ulaunch/lang/", "switch/uManager.nro")):
            dst = stage_dir / name
            dst.parent.mkdir(parents=True, exist_ok=True)
            dst.write_bytes(zf.read(info))
if not found_exefs:
    raise SystemExit("ERROR: exefs.nsp not found in pinned XorTroll/uLaunch zip")
PY

cat > "$ULAUNCH_STAGE/config/cevlon/config.example.json" <<'JSON'
{
  "hub_url": "http://192.0.2.10:8198",
  "device_token": "",
  "device_id": "nintendo_switch",
  "device_name": "Nintendo Switch",
  "mqtt_host": "192.0.2.10",
  "mqtt_port": 1883,
  "mqtt_user": "",
  "mqtt_password": "",
  "mqtt_topic_prefix": "cevlon/device",
  "ulaunch_enabled": false,
  "bg_music_enabled": true,
  "language": "en_US"
}
JSON

cat > "$ULAUNCH_STAGE/README-ULAUNCH.txt" <<'TXT'
uLaunch Home Menu Replacement is DISABLED by default.
To enable it safely:
1. Extract this pack alongside the Standalone pack onto your Switch SD card.
2. Open Cevlon TV -> Settings -> "Use uLaunch as Home Menu" -> Enable.
3. Reboot to activate (disable the same toggle anytime to restore stock HOME).
Credits: XorTroll/uLaunch (GPL-2.0) | Cevlon (GPL-3.0-only)
TXT

ULAUNCH_ZIP="$OUT_DIR/Cevlon-Switch-uLaunch-v${APP_VERSION}.zip"
python3 - "$ULAUNCH_STAGE" "$ULAUNCH_ZIP" <<'PY'
import pathlib, sys, zipfile
src, dst = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
with zipfile.ZipFile(dst, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    for f in sorted(src.rglob("*")):
        if f.is_file():
            zf.write(f, f.relative_to(src).as_posix())
PY
echo "Built $ULAUNCH_ZIP"

# 2. Build Native Switch Binaries using devkitA64 / libnx
STANDALONE_STAGE="$WORK_TMP/standalone-pack"
mkdir -p "$STANDALONE_STAGE/switch/cevlon-tv/stage/atmosphere/contents/00FF000043455601" \
         "$STANDALONE_STAGE/switch/cevlon-tv/stage/atmosphere/contents/00FF000043455602" \
         "$STANDALONE_STAGE/switch/cevlon-tv/stage/switch/.overlays" \
         "$STANDALONE_STAGE/atmosphere/contents/00FF000043455601/flags" \
         "$STANDALONE_STAGE/atmosphere/contents/00FF000043455602/flags" \
         "$STANDALONE_STAGE/switch/.overlays" \
         "$STANDALONE_STAGE/config/cevlon"
cp "$ULAUNCH_STAGE/config/cevlon/config.example.json" "$STANDALONE_STAGE/config/cevlon/config.example.json"
[[ -f "$ULAUNCH_STAGE/README-SWITCH.md" ]] && cp "$ULAUNCH_STAGE/README-SWITCH.md" "$STANDALONE_STAGE/README-SWITCH.md"
[[ -f "$ULAUNCH_STAGE/THIRD_PARTY_NOTICES.md" ]] && cp "$ULAUNCH_STAGE/THIRD_PARTY_NOTICES.md" "$STANDALONE_STAGE/THIRD_PARTY_NOTICES.md"

DEVKITPRO_DIR="${DEVKITPRO:-/opt/devkitpro}"
if [[ ! -d "$DEVKITPRO_DIR/libnx" || ! -x "$DEVKITPRO_DIR/devkitA64/bin/aarch64-none-elf-g++" ]]; then
    echo "ERROR: devkitA64/libnx not found at $DEVKITPRO_DIR" >&2
    exit 1
fi

export DEVKITPRO="$DEVKITPRO_DIR"
export DEVKITARM="$DEVKITPRO/devkitARM"
export DEVKITA64="$DEVKITPRO/devkitA64"
export PATH="$DEVKITPRO/tools/bin:$DEVKITA64/bin:$PATH"

if command -v dkp-pacman >/dev/null 2>&1; then
    echo "Ensuring required Switch portlibs are installed..."
    dkp-pacman -Sy --noconfirm --needed switch-sdl2 switch-sdl2_image switch-sdl2_ttf switch-curl switch-mbedtls switch-zlib || true
    if dkp-pacman -S --noconfirm --needed switch-libmpv switch-ffmpeg; then
        export CEVLON_WITH_MPV=1
    else
        echo "WARNING: switch-libmpv unavailable; building app without embedded libmpv."
        export CEVLON_WITH_MPV=0
    fi
fi

echo "Fetching pinned ${LIBTESLA_REPO} @ ${LIBTESLA_SHA}..."
mkdir -p "$WORK_TMP/libtesla"
curl -fsSL "https://github.com/${LIBTESLA_REPO}/archive/${LIBTESLA_SHA}.tar.gz" \
    | tar -xz --strip-components=1 -C "$WORK_TMP/libtesla"

make -C "$SWITCH_DIR/app" APP_VERSION="$APP_VERSION" CEVLON_WITH_MPV="${CEVLON_WITH_MPV:-0}"
make -C "$SWITCH_DIR/sysmodule"
make -C "$SWITCH_DIR/audio-sysmodule"
make -C "$SWITCH_DIR/hud-overlay" APP_VERSION="$APP_VERSION" LIBTESLA_DIR="$WORK_TMP/libtesla"

cp "$SWITCH_DIR/app/cevlon-tv.nro" "$STANDALONE_STAGE/switch/cevlon-tv/cevlon-tv.nro"
cp "$SWITCH_DIR/app/cevlon-tv.nacp" "$STANDALONE_STAGE/switch/cevlon-tv/cevlon-tv.nacp"
cp "$SWITCH_DIR/app/cevlon-tv.nro" "$OUT_DIR/cevlon-tv-v${APP_VERSION}.nro"

cp "$SWITCH_DIR/sysmodule/cevlon-mqtt.nsp" "$STANDALONE_STAGE/atmosphere/contents/00FF000043455601/exefs.nsp"
cp "$SWITCH_DIR/sysmodule/cevlon-mqtt.nsp" "$STANDALONE_STAGE/switch/cevlon-tv/stage/atmosphere/contents/00FF000043455601/exefs.nsp"
: > "$STANDALONE_STAGE/atmosphere/contents/00FF000043455601/flags/boot2.flag"

cp "$SWITCH_DIR/audio-sysmodule/cevlon-audio.nsp" "$STANDALONE_STAGE/atmosphere/contents/00FF000043455602/exefs.nsp"
cp "$SWITCH_DIR/audio-sysmodule/cevlon-audio.nsp" "$STANDALONE_STAGE/switch/cevlon-tv/stage/atmosphere/contents/00FF000043455602/exefs.nsp"
: > "$STANDALONE_STAGE/atmosphere/contents/00FF000043455602/flags/boot2.flag"

cp "$SWITCH_DIR/hud-overlay/cevlon-hud.ovl" "$STANDALONE_STAGE/switch/.overlays/cevlon-hud.ovl"
cp "$SWITCH_DIR/hud-overlay/cevlon-hud.ovl" "$STANDALONE_STAGE/switch/cevlon-tv/stage/switch/.overlays/cevlon-hud.ovl"

# 3. Optional signed installable forwarder NSP via nx-hbloader + hacBrewPack
bash "$SWITCH_DIR/overlay/standalone/scripts/build_nsp.sh" \
    --nro "$SWITCH_DIR/app/cevlon-tv.nro" \
    --nacp "$SWITCH_DIR/app/cevlon-tv.nacp" \
    --icon "$SWITCH_DIR/app/icon.jpg" \
    --version "$APP_VERSION" \
    --upstream-json "$UPSTREAM_JSON" \
    --out-dir "$OUT_DIR"
if [[ -f "$OUT_DIR/cevlon-tv-v${APP_VERSION}.nsp" ]]; then
    cp "$OUT_DIR/cevlon-tv-v${APP_VERSION}.nsp" "$STANDALONE_STAGE/cevlon-tv-v${APP_VERSION}.nsp"
elif [[ -f "$OUT_DIR/cevlon-tv.nsp" ]]; then
    cp "$OUT_DIR/cevlon-tv.nsp" "$STANDALONE_STAGE/cevlon-tv-v${APP_VERSION}.nsp"
fi

STANDALONE_ZIP="$OUT_DIR/Cevlon-Switch-Standalone-v${APP_VERSION}.zip"
python3 - "$STANDALONE_STAGE" "$STANDALONE_ZIP" <<'PY'
import pathlib, sys, zipfile
src, dst = pathlib.Path(sys.argv[1]), pathlib.Path(sys.argv[2])
with zipfile.ZipFile(dst, "w", compression=zipfile.ZIP_DEFLATED) as zf:
    for f in sorted(src.rglob("*")):
        if f.is_file():
            zf.write(f, f.relative_to(src).as_posix())
PY
echo "Built $STANDALONE_ZIP"

(
    cd "$OUT_DIR"
    shopt -s nullglob
    sha256sum Cevlon-Switch-*.zip cevlon-tv-*.nro cevlon-tv-*.nsp > "SHA256SUMS-switch-v${APP_VERSION}.txt"
    cat "SHA256SUMS-switch-v${APP_VERSION}.txt"
)
echo "=== Switch Build Complete (repo-template: $REPO_TEMPLATE_ROOT) ==="
echo "Credits: XorTroll/uLaunch (GPL-2.0)"

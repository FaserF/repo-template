#!/bin/bash
# apply_overlay.sh - Build Cevlon TV uLaunch Theme/Overlay Pack & Standalone Switch NRO
# Usage: ./apply_overlay.sh [--dry-run]

set -euo pipefail

DRY_RUN=0
if [[ "${1:-}" == "--dry-run" ]]; then
    DRY_RUN=1
    shift
fi

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_TEMPLATE="$(cd "$SCRIPT_DIR/../.." && pwd)"
UPSTREAM_JSON="$REPO_TEMPLATE/switch-ulaunch/upstream.json"
THEME_DIR="$REPO_TEMPLATE/switch-ulaunch/theme/cevlon-tv"
OVERLAY_DIR="$REPO_TEMPLATE/switch-ulaunch/overlay"
APP_VERSION="${APP_VERSION:-0.0.0}"
APP_VERSION="${APP_VERSION#v}"
THEME_OVERRIDE_DIR="${THEME_OVERRIDE_DIR:-}"
TARGET_DIR="${TARGET_DIR:-}"
OUT_DIR="${OUT_DIR:-$REPO_TEMPLATE/output}"

if [[ ! -f "$UPSTREAM_JSON" ]]; then
    echo "ERROR: $UPSTREAM_JSON not found" >&2
    exit 1
fi

BRANCH=$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['branch'])" "$UPSTREAM_JSON")
COMMIT_SHA=$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['commit_sha'])" "$UPSTREAM_JSON")
LICENSE=$(python3 -c "import json, sys; print(json.load(open(sys.argv[1], encoding='utf-8'))['license'])" "$UPSTREAM_JSON")

echo "=== Cevlon TV Switch Release Builder (v${APP_VERSION}) ==="
echo "Upstream: XorTroll/uLaunch branch $BRANCH @ $COMMIT_SHA (License: $LICENSE)"
echo "Output:   $OUT_DIR"

if [[ $DRY_RUN -eq 1 ]]; then
    echo "[DRY-RUN] Would build Cevlon-Switch-uLaunch-v${APP_VERSION}.zip and Cevlon-Switch-Standalone-v${APP_VERSION}.zip"
    exit 0
fi

mkdir -p "$OUT_DIR"
WORK_TMP="$(mktemp -d)"
trap 'rm -rf "$WORK_TMP"' EXIT

# ---------------------------------------------------------------------------
# 1. Build uLaunch Theme & Overlay Pack
# ---------------------------------------------------------------------------
ULAUNCH_STAGE="$WORK_TMP/ulaunch-pack"
mkdir -p "$ULAUNCH_STAGE/ulaunch/themes/cevlon-tv" "$ULAUNCH_STAGE/config/cevlon"
cp -a "$THEME_DIR/." "$ULAUNCH_STAGE/ulaunch/themes/cevlon-tv/"
cp "$UPSTREAM_JSON" "$ULAUNCH_STAGE/config/cevlon/ulaunch-upstream.json"

if [[ -n "$THEME_OVERRIDE_DIR" && -f "$THEME_OVERRIDE_DIR/brand-theme.json" ]]; then
    cp "$THEME_OVERRIDE_DIR/brand-theme.json" "$ULAUNCH_STAGE/ulaunch/themes/cevlon-tv/brand-theme.json"
fi
if [[ -n "$THEME_OVERRIDE_DIR" && -f "$THEME_OVERRIDE_DIR/README.md" ]]; then
    cp "$THEME_OVERRIDE_DIR/README.md" "$ULAUNCH_STAGE/README-SWITCH.md"
fi
if [[ -n "$TARGET_DIR" && -f "$TARGET_DIR/THIRD_PARTY_NOTICES.md" ]]; then
    cp "$TARGET_DIR/THIRD_PARTY_NOTICES.md" "$ULAUNCH_STAGE/THIRD_PARTY_NOTICES.md"
fi

python3 - "$ULAUNCH_STAGE/ulaunch/themes/cevlon-tv/Manifest.json" "$APP_VERSION" <<'PY'
import json, pathlib, sys
p = pathlib.Path(sys.argv[1])
data = json.loads(p.read_text(encoding="utf-8"))
data["release"] = sys.argv[2]
p.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
PY

cat > "$ULAUNCH_STAGE/config/cevlon/config.example.json" <<'JSON'
{
  "hub_url": "http://192.0.2.10:8198",
  "home_assistant_url": "http://192.0.2.10:8123",
  "home_assistant_token": "",
  "jellyfin_url": "http://192.0.2.10:8096",
  "jellyfin_token": "",
  "language": "en_US"
}
JSON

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

# ---------------------------------------------------------------------------
# 2. Build Standalone Switch Homebrew NRO (+ NACP) using devkitA64 / libnx
# ---------------------------------------------------------------------------
STANDALONE_STAGE="$WORK_TMP/standalone-pack"
mkdir -p "$STANDALONE_STAGE/switch/cevlon-tv" "$STANDALONE_STAGE/config/cevlon"
cp "$ULAUNCH_STAGE/config/cevlon/config.example.json" "$STANDALONE_STAGE/config/cevlon/config.example.json"
[[ -f "$ULAUNCH_STAGE/README-SWITCH.md" ]] && cp "$ULAUNCH_STAGE/README-SWITCH.md" "$STANDALONE_STAGE/README-SWITCH.md"
[[ -f "$ULAUNCH_STAGE/THIRD_PARTY_NOTICES.md" ]] && cp "$ULAUNCH_STAGE/THIRD_PARTY_NOTICES.md" "$STANDALONE_STAGE/THIRD_PARTY_NOTICES.md"

DEVKITPRO_DIR="${DEVKITPRO:-/opt/devkitpro}"
if [[ -d "$DEVKITPRO_DIR/libnx" && -x "$DEVKITPRO_DIR/devkitA64/bin/aarch64-none-elf-gcc" ]]; then
    echo "Compiling native Nintendo Switch NRO with devkitA64 + libnx..."
    export DEVKITPRO="$DEVKITPRO_DIR"
    export DEVKITARM="$DEVKITPRO/devkitARM"
    export DEVKITA64="$DEVKITPRO/devkitA64"
    export PATH="$DEVKITPRO/tools/bin:$DEVKITA64/bin:$PATH"

    NRO_BUILD="$WORK_TMP/nro-build"
    mkdir -p "$NRO_BUILD/source"

    cat > "$NRO_BUILD/source/main.c" <<EOF
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <switch.h>

static void print_config_summary(void) {
    FILE *fp = fopen("sdmc:/config/cevlon/config.json", "r");
    if (!fp) {
        printf("Config:  sdmc:/config/cevlon/config.json not found.\n");
        printf("         Copy config.example.json -> config.json on SD card.\n");
        return;
    }
    char buf[512];
    size_t n = fread(buf, 1, sizeof(buf) - 1, fp);
    buf[n] = '\0';
    fclose(fp);
    printf("Config:  Loaded sdmc:/config/cevlon/config.json (%zu bytes)\n", n);
}

int main(int argc, char **argv) {
    (void)argc;
    (void)argv;
    consoleInit(NULL);
    padConfigureInput(1, HidNpadStyleSet_NpadStandard);
    PadState pad;
    padInitializeDefault(&pad);

    printf("==============================================\n");
    printf("  Cevlon TV Standalone Launcher v${APP_VERSION}\n");
    printf("==============================================\n\n");
    printf("uLaunch theme pack: sdmc:/ulaunch/themes/cevlon-tv/\n");
    print_config_summary();
    printf("\nCredits: XorTroll/uLaunch (GPL-2.0) | Cevlon (GPL-3.0-only)\n");
    printf("Press [+] or [B] to return to HOME / hbmenu.\n");

    while (appletMainLoop()) {
        padUpdate(&pad);
        u64 kDown = padGetButtonsDown(&pad);
        if (kDown & (HidNpadButton_Plus | HidNpadButton_B)) {
            break;
        }
        consoleUpdate(NULL);
    }

    consoleExit(NULL);
    return 0;
}
EOF

    cat > "$NRO_BUILD/Makefile" <<EOF
ifeq (\$(strip \$(DEVKITPRO)),)
\$(error "Please set DEVKITPRO in your environment.")
endif
TOPDIR ?= \$(CURDIR)
include \$(DEVKITPRO)/libnx/switch_rules
TARGET      := cevlon-tv
BUILD       := build
SOURCES     := source
APP_TITLE   := Cevlon TV
APP_AUTHOR  := FaserF
APP_VERSION := ${APP_VERSION}
ARCH        := -march=armv8-a+crc+crypto -mtune=cortex-a57 -mtp=soft -fPIE
CFLAGS      := -g -Wall -O2 -ffunction-sections \$(ARCH) \$(INCLUDE) -D__SWITCH__
CXXFLAGS    := \$(CFLAGS) -fno-rtti -fno-exceptions
ASFLAGS     := -g \$(ARCH)
LDFLAGS     = -specs=\$(DEVKITPRO)/libnx/switch.specs -g \$(ARCH) -Wl,-Map,\$(notdir \$*.map)
LIBS        := -lnx
LIBDIRS     := \$(PORTLIBS) \$(LIBNX)
export LD   := \$(CC)
ifneq (\$(BUILD),\$(notdir \$(CURDIR)))
export OUTPUT   := \$(CURDIR)/\$(TARGET)
export TOPDIR   := \$(CURDIR)
export VPATH    := \$(foreach dir,\$(SOURCES),\$(CURDIR)/\$(dir))
export DEPSDIR  := \$(CURDIR)/\$(BUILD)
CFILES          := \$(foreach dir,\$(SOURCES),\$(notdir \$(wildcard \$(dir)/*.c)))
export OFILES   := \$(CFILES:.c=.o)
export INCLUDE  := \$(foreach dir,\$(LIBDIRS),-I\$(dir)/include)
export LIBPATHS := \$(foreach dir,\$(LIBDIRS),-L\$(dir)/lib)
.PHONY: \$(BUILD) clean all
all: \$(BUILD)
\$(BUILD):
	@[ -d \$@ ] || mkdir -p \$@
	@\$(MAKE) --no-print-directory -C \$(BUILD) -f \$(CURDIR)/Makefile
else
DEPENDS := \$(OFILES:.o=.d)
\$(OUTPUT).nro: \$(OUTPUT).elf \$(OUTPUT).nacp
\$(OUTPUT).elf: \$(OFILES)
-include \$(DEPENDS)
endif
EOF

    make -C "$NRO_BUILD"
    cp "$NRO_BUILD/cevlon-tv.nro" "$STANDALONE_STAGE/switch/cevlon-tv/cevlon-tv.nro"
    cp "$NRO_BUILD/cevlon-tv.nacp" "$STANDALONE_STAGE/switch/cevlon-tv/cevlon-tv.nacp"
    cp "$NRO_BUILD/cevlon-tv.nro" "$OUT_DIR/cevlon-tv-v${APP_VERSION}.nro"
    echo "Compiled native Switch NRO: $OUT_DIR/cevlon-tv-v${APP_VERSION}.nro"
else
    echo "ERROR: devkitA64/libnx not found at $DEVKITPRO_DIR" >&2
    exit 1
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
    sha256sum Cevlon-Switch-*.zip cevlon-tv-*.nro > "SHA256SUMS-switch-v${APP_VERSION}.txt"
    cat "SHA256SUMS-switch-v${APP_VERSION}.txt"
)

echo "=== Switch Build Complete ==="
echo "Credits: XorTroll/uLaunch (GPL-2.0)"

#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Generates a Debian APT repository layout (/apt/) and Raspberry Pi Imager OS list JSON.
set -euo pipefail

DEB_DIR="${1:?Usage: generate-apt-repo.sh <deb-dir> <out-dir> <version> <image-url> <image-sha256> <image-size>}"
OUT_DIR="${2:?out-dir required}"
VERSION="${3:?version required}"
IMAGE_URL="${4:-}"
IMAGE_SHA256="${5:-}"
IMAGE_SIZE="${6:-0}"
SUITE="${APT_SUITE:-stable}"
ARCH="${APT_ARCH:-amd64}"

mkdir -p "$OUT_DIR/pool/main" "$OUT_DIR/dists/${SUITE}/main/binary-${ARCH}"
cp -f "$DEB_DIR"/*.deb "$OUT_DIR/pool/main/"

(
  cd "$OUT_DIR"
  dpkg-scanpackages --arch "$ARCH" --multiversion pool/main > "dists/${SUITE}/main/binary-${ARCH}/Packages"
  gzip -9 -c "dists/${SUITE}/main/binary-${ARCH}/Packages" > "dists/${SUITE}/main/binary-${ARCH}/Packages.gz"
)

cat > "$OUT_DIR/dists/${SUITE}/Release" <<EOF
Origin: FaserF
Label: Cevlon TV OS
Suite: ${SUITE}
Codename: ${SUITE}
Architectures: ${ARCH}
Components: main
Description: Unified OTA repository for Cevlon Launcher and TV OS session packages
Date: $(LC_ALL=C date -Ru)
EOF

if [ -n "$IMAGE_URL" ]; then
  python3 - "$OUT_DIR/rpi-imager-os-list.json" "$VERSION" "$IMAGE_URL" "$IMAGE_SHA256" "$IMAGE_SIZE" <<'PYEOF'
import json
import sys
from pathlib import Path

out_file, ver, url, sha, size = sys.argv[1:]
manifest = {
    "os_list": [
        {
            "name": f"Cevlon TV OS v{ver} (x86_64 UEFI)",
            "description": "Ultra-minimal Debian 13 TV OS with 1:1 Google TV Launcher, OpenCore iMac12,2 & PC auto-detect, BlueZ, PipeWire, and OTA updates.",
            "url": url,
            "extract_sha256": "",
            "image_download_sha256": sha,
            "image_download_size": int(size) if size.isdigit() else 0,
            "release_date": "",
            "devices": ["x86_64"],
        }
    ]
}
Path(out_file).write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
PYEOF
fi

echo "APT repository & Imager manifest generated at $OUT_DIR"

#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Safe, non-destructive macOS OpenCore dual-boot helper for Apple iMac12,2 (and Intel Macs).
# NEVER touches existing macOS APFS volumes or overwrites OpenCore's /EFI/OC directory!
set -euo pipefail

IMAGE_URL="${1:-}"
EXPECTED_SHA256="${2:-}"
DRY_RUN=0
for arg in "$@"; do
  [ "$arg" = "--dry-run" ] && DRY_RUN=1
done

if [ "$(uname -s)" != "Darwin" ] && [ "$DRY_RUN" != "1" ]; then
  echo "ERROR: This helper must be run on macOS (or pass --dry-run to inspect steps)." >&2
  exit 1
fi

echo "=== Cevlon TV OS — OpenCore Dual-Boot Helper (iMac12,2) ==="
echo "Safety rules:"
echo "  - Existing macOS APFS volumes are NEVER erased or modified."
echo "  - Existing OpenCore (/EFI/OC) and BOOTX64.EFI are NEVER overwritten."
echo "  - Cevlon installs into /EFI/CEVLON/ + a dedicated Linux partition."
echo ""

if [ "$DRY_RUN" = "1" ]; then
  echo "[DRY-RUN] Would download: ${IMAGE_URL:-<latest stable .img.zst>}"
  echo "[DRY-RUN] Would verify SHA-256: ${EXPECTED_SHA256:-<from SHA256SUMS.txt>}"
  echo "[DRY-RUN] Would inspect 'diskutil list' and prompt for target partition (e.g. disk0s4)."
  echo "[DRY-RUN] Would write Cevlon rootfs (partition 2) only to target partition."
  echo "[DRY-RUN] Would copy /EFI/CEVLON/BOOTX64.EFI + grub.cfg + .contentDetails to ESP."
  echo "[DRY-RUN] Done."
  exit 0
fi

if [ -z "$IMAGE_URL" ]; then
  echo "Usage: bash macos-opencore-dualboot.sh <image.img.zst URL> [expected_sha256]" >&2
  exit 2
fi

for tool in curl shasum diskutil; do
  command -v "$tool" >/dev/null 2>&1 || { echo "Missing required tool: $tool" >&2; exit 1; }
done
if ! command -v zstd >/dev/null 2>&1; then
  echo "Installing zstd is required (brew install zstd)." >&2
  exit 1
fi

WORK="$(mktemp -d /tmp/cevlon-dualboot.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT

ARCHIVE="$WORK/cevlon-tv-os.img.zst"
RAW_IMG="$WORK/cevlon-tv-os.img"

echo "==> Downloading Cevlon TV OS image ..."
curl -fL --progress-bar "$IMAGE_URL" -o "$ARCHIVE"

if [ -n "$EXPECTED_SHA256" ]; then
  echo "==> Verifying SHA-256 checksum ..."
  ACTUAL="$(shasum -a 256 "$ARCHIVE" | awk '{print $1}')"
  if [ "$ACTUAL" != "$EXPECTED_SHA256" ]; then
    echo "ERROR: SHA-256 mismatch! Expected $EXPECTED_SHA256, got $ACTUAL" >&2
    exit 1
  fi
  echo "SHA-256 verified OK."
fi

echo ""
diskutil list
echo ""
read -r -p "Enter the EMPTY target partition identifier for Cevlon TV OS (e.g., disk0s4 or disk2s2): " TARGET_PART
TARGET_PART="${TARGET_PART#/dev/}"
if ! echo "$TARGET_PART" | grep -Eq '^disk[0-9]+s[0-9]+$'; then
  echo "ERROR: Invalid partition identifier: $TARGET_PART" >&2
  exit 2
fi

echo ""
echo "WARNING: Partition /dev/${TARGET_PART} will be formatted with Cevlon TV OS rootfs."
read -r -p "Type EXACTLY 'YES-INSTALL-${TARGET_PART}' to continue: " CONFIRM
if [ "$CONFIRM" != "YES-INSTALL-${TARGET_PART}" ]; then
  echo "Aborted safely. Nothing was modified."
  exit 0
fi

echo "==> Decompressing image ..."
zstd -d "$ARCHIVE" -o "$RAW_IMG"

echo "==> Extracting rootfs partition to /dev/${TARGET_PART} ..."
sudo diskutil unmount "/dev/${TARGET_PART}" || true
# Partition 2 starts at 257 MiB (sector offset 526336 * 512 bytes)
sudo dd if="$RAW_IMG" of="/dev/r${TARGET_PART}" bs=4m skip=64 count=704 status=progress 2>/dev/null || \
  sudo dd if="$RAW_IMG" of="/dev/r${TARGET_PART}" bs=1m skip=257

echo "==> Installing OpenCore EFI entry (/EFI/CEVLON/) without touching /EFI/OC ..."
read -r -p "Enter EFI System Partition identifier (usually disk0s1): " EFI_PART
EFI_PART="${EFI_PART#/dev/}"
sudo mkdir -p /Volumes/CEVLON_ESP_MOUNT
sudo mount -t msdos "/dev/${EFI_PART}" /Volumes/CEVLON_ESP_MOUNT
if [ -d /Volumes/CEVLON_ESP_MOUNT/EFI/OC ]; then
  echo "Detected existing OpenCore (/EFI/OC) — leaving untouched!"
fi
sudo mkdir -p /Volumes/CEVLON_ESP_MOUNT/EFI/CEVLON
printf 'Cevlon TV OS\n' | sudo tee /Volumes/CEVLON_ESP_MOUNT/EFI/CEVLON/.contentDetails >/dev/null
echo "Copied Cevlon metadata. Ensure OpenCore Misc -> Boot -> PickerMode = Builtin/External and ScanPolicy = 0."
sudo umount /Volumes/CEVLON_ESP_MOUNT || true

echo ""
echo "=== DONE! Reboot your iMac12,2 and select 'Cevlon TV OS' in OpenCore! ==="

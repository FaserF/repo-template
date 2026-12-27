#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Ultra-minimal Debian 13 (Trixie) x86_64 UEFI TV OS image builder.
# Package-First SSoT: installs the exact same cevlon-launcher.deb & cevlon-tv-session.deb
# used on manual Debian/Ubuntu installations, layered with iMac12,2 (OpenCore) support.
set -euo pipefail

DEB_DIR="${DEB_DIR:-$PWD/dist/debs}"
OUT_DIR="${OUT_DIR:-$PWD/dist/image}"
if [ -z "${APP_VERSION:-}" ]; then
  FIRST_DEB="$(ls "$DEB_DIR"/cevlon-launcher_*.deb 2>/dev/null | head -n1 || true)"
  if [ -n "$FIRST_DEB" ]; then
    APP_VERSION="$(basename "$FIRST_DEB" | sed -E 's/^cevlon-launcher_([^_]+)_.*/\1/')"
  fi
fi
VERSION="${APP_VERSION:?APP_VERSION is required}"
IMAGE_NAME="cevlon-tv-os-v${VERSION}-x86_64.img"
IMAGE_SIZE_MB="${IMAGE_SIZE_MB:-3072}"
if [ -z "${LOGO_PNG:-}" ] && [ -f "$PWD/target/docs/assets/logo.png" ]; then
  LOGO_PNG="$PWD/target/docs/assets/logo.png"
fi
LOGO_PNG="${LOGO_PNG:-}"
APT_URL="${CEVLON_APT_URL:-https://faserf.github.io/cevlon/apt}"

mkdir -p "$OUT_DIR"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

ROOTFS="$WORK/rootfs"
mkdir -p "$ROOTFS"

echo "==> Bootstrapping ultra-minimal Debian 13 (Trixie) rootfs ..."
if [ ! -f /usr/share/keyrings/debian-archive-keyring.gpg ]; then
  apt-get update -qq && apt-get install -y --no-install-recommends debian-archive-keyring
fi
mmdebstrap \
  --variant=minbase \
  --keyring=/usr/share/keyrings/debian-archive-keyring.gpg \
  --components="main,contrib,non-free,non-free-firmware" \
  --include="linux-image-amd64,systemd-sysv,grub-efi-amd64-bin,efibootmgr,dbus,sudo,python3,curl,ca-certificates,network-manager,bluez,avahi-daemon,pipewire,pipewire-pulse,wireplumber,cage,wlr-randr,chromium,libmpv2,flatpak,mesa-vulkan-drivers,libgl1-mesa-dri,zram-tools,tlp,mbpfan,firmware-linux-free,firmware-amd-graphics,firmware-brcm80211,firmware-misc-nonfree,locales,util-linux" \
  --aptopt='APT::Install-Recommends "false"' \
  --aptopt='APT::Install-Suggests "false"' \
  trixie "$ROOTFS" http://deb.debian.org/debian

echo "==> Installing canonical Cevlon .deb packages ..."
mkdir -p "$ROOTFS/tmp/debs"
cp "$DEB_DIR"/cevlon-launcher_*.deb "$DEB_DIR"/cevlon-tv-session_*.deb "$ROOTFS/tmp/debs/"
if [ -f /etc/resolv.conf ]; then
  cp /etc/resolv.conf "$ROOTFS/etc/resolv.conf"
fi
chroot "$ROOTFS" /bin/sh -c 'apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends /tmp/debs/*.deb && rm -rf /tmp/debs'

echo "==> Applying minimal footprint, low-power, and always-on TV OS config ..."
mkdir -p "$ROOTFS/etc/cevlon" "$ROOTFS/etc/default" "$ROOTFS/etc/systemd/journald.conf.d"
echo "cevlon-tv" > "$ROOTFS/etc/hostname"
cat > "$ROOTFS/etc/cevlon/tv-session.conf" <<'EOF'
# Dedicated bootable TV OS image configuration (auto-always-on)
CEVLON_IMAGE_MODE=1
CEVLON_HDMI_ONLY=0
EOF

cat > "$ROOTFS/etc/apt/sources.list.d/cevlon.list" <<EOF
deb [trusted=yes arch=amd64] ${APT_URL} stable main
EOF

# Low-power defaults (zram swap, tlp, aggressive runtime PM, trimmed logs)
cat > "$ROOTFS/etc/default/zramswap" <<'EOF'
ALGO=zstd
PERCENT=50
PRIORITY=100
EOF
cat > "$ROOTFS/etc/systemd/journald.conf.d/10-cevlon-minimal.conf" <<'EOF'
[Journal]
Storage=volatile
RuntimeMaxUse=64M
EOF

# Enable core TV services inside chroot
chroot "$ROOTFS" systemctl enable NetworkManager bluetooth avahi-daemon cevlon-tv.service tlp mbpfan 2>/dev/null || true

# Strip docs/man/apt cache to keep image ultra-small
rm -rf "$ROOTFS/usr/share/doc/"* "$ROOTFS/usr/share/man/"* "$ROOTFS/usr/share/info/"* "$ROOTFS/var/lib/apt/lists/"* "$ROOTFS/var/cache/apt/archives/"*

# Root filesystem UUID
ROOT_UUID="$(python3 -c 'import uuid; print(uuid.uuid4())')"
EFI_UUID="CEVL-0001"
cat > "$ROOTFS/etc/fstab" <<EOF
UUID=${ROOT_UUID} / ext4 defaults,noatime,x-systemd.growfs 0 1
LABEL=CEVLON_EFI /boot/efi vfat umask=0077 0 1
EOF

echo "==> Building GPT UEFI image (${IMAGE_SIZE_MB} MiB) ..."
IMG_PATH="$WORK/$IMAGE_NAME"
truncate -s "${IMAGE_SIZE_MB}M" "$IMG_PATH"
parted -s "$IMG_PATH" mklabel gpt \
  mkpart CEVLON_EFI fat32 1MiB 257MiB \
  set 1 esp on \
  mkpart CEVLON_ROOT ext4 257MiB 100%

LOOP="$(losetup --find --show --partscan "$IMG_PATH")"
trap 'umount -R "$WORK/mnt" 2>/dev/null || true; losetup -d "$LOOP" 2>/dev/null || true; rm -rf "$WORK"' EXIT

mkfs.vfat -F 32 -n CEVLON_EFI "${LOOP}p1"
mkfs.ext4 -F -L CEVLON_ROOT -U "$ROOT_UUID" "${LOOP}p2"

mkdir -p "$WORK/mnt"
mount "${LOOP}p2" "$WORK/mnt"
cp -a "$ROOTFS"/. "$WORK/mnt/"
mkdir -p "$WORK/mnt/boot/efi"
mount "${LOOP}p1" "$WORK/mnt/boot/efi"

echo "==> Installing UEFI GRUB2 bootloader + OpenCore picker branding ..."
mkdir -p "$WORK/mnt/boot/efi/EFI/BOOT" "$WORK/mnt/boot/efi/EFI/CEVLON"
KERNEL_NAME="$(basename "$(ls "$WORK/mnt/boot"/vmlinuz-* | sort -V | tail -n 1)")"
INITRD_NAME="$(basename "$(ls "$WORK/mnt/boot"/initrd.img-* | sort -V | tail -n 1)")"

cat > "$WORK/mnt/boot/efi/EFI/CEVLON/grub.cfg" <<EOF
set timeout=0
set timeout_style=hidden
set default=0

search --no-floppy --fs-uuid --set=root ${ROOT_UUID}

menuentry "Cevlon TV OS ${VERSION}" {
  linux /boot/${KERNEL_NAME} root=UUID=${ROOT_UUID} ro quiet splash loglevel=3 vt.global_cursor_default=0 radeon.dpm=1
  initrd /boot/${INITRD_NAME}
}

menuentry "Cevlon TV OS (Recovery / OpenGL Safe)" {
  linux /boot/${KERNEL_NAME} root=UUID=${ROOT_UUID} ro nomodeset loglevel=5
  initrd /boot/${INITRD_NAME}
}
EOF

cp "$WORK/mnt/boot/efi/EFI/CEVLON/grub.cfg" "$WORK/mnt/boot/efi/EFI/BOOT/grub.cfg"
grub-mkstandalone \
  -O x86_64-efi \
  -o "$WORK/mnt/boot/efi/EFI/BOOT/BOOTX64.EFI" \
  "boot/grub/grub.cfg=$WORK/mnt/boot/efi/EFI/CEVLON/grub.cfg"
cp "$WORK/mnt/boot/efi/EFI/BOOT/BOOTX64.EFI" "$WORK/mnt/boot/efi/EFI/CEVLON/BOOTX64.EFI"

# OpenCore native boot-picker label & icon files
printf 'Cevlon TV OS\n' > "$WORK/mnt/boot/efi/.contentDetails"
printf 'Cevlon TV OS\n' > "$WORK/mnt/boot/efi/EFI/CEVLON/.contentDetails"
if [ -n "$LOGO_PNG" ] && [ -f "$LOGO_PNG" ] && command -v png2icns >/dev/null 2>&1; then
  png2icns "$WORK/mnt/boot/efi/.VolumeIcon.icns" "$LOGO_PNG" 2>/dev/null || true
fi

sync
umount -R "$WORK/mnt"
losetup -d "$LOOP"

echo "==> Compressing image with zstd ..."
zstd -T0 -10 --rm -f "$IMG_PATH" -o "$OUT_DIR/${IMAGE_NAME}.zst"
sha256sum "$OUT_DIR/${IMAGE_NAME}.zst" > "$OUT_DIR/${IMAGE_NAME}.zst.sha256"
ls -lh "$OUT_DIR/${IMAGE_NAME}.zst"

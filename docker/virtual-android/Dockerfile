# Multi-arch Virtual Android image for FaserF CI, Dell Precision, Oracle VM, and local dev.
# - amd64 (GitHub CI): Android 16 via teddynight/redroid16 (includes remote-android/redroid-patches#5 fix)
# - arm64 (Oracle VM): Android 15 via redroid/redroid (avoids redroid-doc#869 InputManagerGlobal NPE on ARM64)
FROM teddynight/redroid16:latest AS base-amd64
FROM redroid/redroid:15.0.0_64only-latest AS base-arm64

FROM base-${TARGETARCH}

LABEL org.opencontainers.image.title="FaserF Virtual Android" \
      org.opencontainers.image.description="Prebuilt Redroid testbed (Android 16 amd64 / Android 15 arm64) with lxcfs support for FaserF CI, CLI, and AI agents" \
      org.opencontainers.image.source="https://github.com/FaserF/repo-template" \
      org.opencontainers.image.licenses="MIT"

COPY --chmod=0644 redroid-lxcfs.rc /vendor/etc/init/redroid-lxcfs.rc
COPY --chmod=0755 provision-android.sh /opt/faserf/provision-android.sh
COPY --chmod=0755 provision-apps.sh /opt/faserf/provision-apps.sh

CMD ["androidboot.redroid_gpu_mode=guest", "androidboot.use_memfd=1"]

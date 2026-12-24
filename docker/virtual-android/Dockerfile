# Thin multi-arch Virtual Android 15 image for FaserF CI, Dell Precision, Oracle VM, and local dev.
# Built atop redroid/redroid:15.0.0_64only-latest (Android rootfs; no host package manager inside).
FROM redroid/redroid:15.0.0_64only-latest

LABEL org.opencontainers.image.title="FaserF Virtual Android 15" \
      org.opencontainers.image.description="Prebuilt Redroid Android 15 testbed for FaserF CI, CLI, and AI agents" \
      org.opencontainers.image.source="https://github.com/FaserF/repo-template" \
      org.opencontainers.image.licenses="MIT"

COPY provision-android.sh /opt/faserf/provision-android.sh

CMD ["androidboot.redroid_gpu_mode=guest", "androidboot.use_memfd=1"]

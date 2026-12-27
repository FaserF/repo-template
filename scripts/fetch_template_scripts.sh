#!/usr/bin/env bash
# Fetch FaserF/repo-template scripts/ once per job via codeload tarball
# (eliminates flaky per-file raw.githubusercontent.com 503 bursts).
# Usage: fetch_template_scripts.sh <template_ref> [dest_dir]
set -euo pipefail

TPL_REF="${1:-v12}"
DEST_DIR="${2:-/tmp/faserf-tpl-scripts}"
STAMP_FILE="${DEST_DIR}/.ref"

if [ -f "$STAMP_FILE" ] && [ "$(cat "$STAMP_FILE" 2>/dev/null || true)" = "$TPL_REF" ]; then
  exit 0
fi

rm -rf "$DEST_DIR"
mkdir -p "$DEST_DIR"
TAR_URL="https://codeload.github.com/FaserF/repo-template/tar.gz/${TPL_REF}"
TMP_TAR="$(mktemp /tmp/faserf-tpl-XXXXXX.tar.gz)"
TMP_EXTRACT="$(mktemp -d /tmp/faserf-tpl-ext-XXXXXX)"
cleanup() {
  rm -rf "$TMP_TAR" "$TMP_EXTRACT"
}
trap cleanup EXIT

if curl -fsSL --connect-timeout 10 --max-time 60 --retry 5 --retry-delay 4 --retry-all-errors "$TAR_URL" -o "$TMP_TAR"; then
  tar -xzf "$TMP_TAR" -C "$TMP_EXTRACT" --strip-components=1 --wildcards '*/scripts/*'
  cp -r "$TMP_EXTRACT/scripts/." "$DEST_DIR/"
  printf '%s' "$TPL_REF" > "$STAMP_FILE"
  exit 0
fi

# Fallback: sparse shallow clone when codeload tarball fails
CLONE_DIR="${TMP_EXTRACT}/repo"
if git clone --depth 1 --filter=blob:none --sparse --branch "$TPL_REF" https://github.com/FaserF/repo-template.git "$CLONE_DIR" 2>/dev/null \
  || git clone --depth 1 --filter=blob:none --sparse https://github.com/FaserF/repo-template.git "$CLONE_DIR"; then
  git -C "$CLONE_DIR" sparse-checkout set scripts
  cp -r "$CLONE_DIR/scripts/." "$DEST_DIR/"
  printf '%s' "$TPL_REF" > "$STAMP_FILE"
  exit 0
fi

echo "::error::Failed to fetch FaserF/repo-template scripts for ref ${TPL_REF}" >&2
exit 1

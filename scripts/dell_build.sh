#!/usr/bin/env bash
# Reusable remote build helper using a persistent-cache Docker worker (e.g. dell-worker).
# Usage:
#   dell_build.sh [--host HOST] dotnet-test <repo-dir> [sln]
#   dell_build.sh [--host HOST] dotnet-build <repo-dir> <csproj> [Configuration]
#   dell_build.sh [--host HOST] gradle <repo-dir> <tasks...>
set -euo pipefail

BUILD_HOST="${BUILD_WORKER_HOST:-dell-worker}"
CACHE_ROOT="${BUILD_WORKER_CACHE_ROOT:-/opt/build-cache}"
DOTNET_IMAGE="${BUILD_DOTNET_IMAGE:-mcr.microsoft.com/dotnet/sdk:10.0}"

if [[ "${1:-}" == "--host" ]]; then
  BUILD_HOST="${2:?--host requires a value}"
  shift 2
fi

MODE="${1:-}"
REPO_DIR="${2:-}"
shift 2 || true

if [[ -z "$MODE" || -z "$REPO_DIR" ]]; then
  echo "Usage: $0 [--host HOST] <dotnet-test|dotnet-build|gradle> <repo-dir> [args...]" >&2
  exit 2
fi

REPO_NAME="$(basename "$REPO_DIR")"
REMOTE_DIR="${CACHE_ROOT}/workspaces/${REPO_NAME}"

sync_repo() {
  ssh -o BatchMode=yes "$BUILD_HOST" "rm -rf '${REMOTE_DIR}' && mkdir -p '${REMOTE_DIR}' '${CACHE_ROOT}/nuget' '${CACHE_ROOT}/gradle' '${CACHE_ROOT}/npm'"
  if command -v rsync >/dev/null 2>&1; then
    rsync -az --delete \
      --exclude '.git' --exclude 'bin/' --exclude 'obj/' --exclude 'build/' --exclude '.gradle/' --exclude 'node_modules/' \
      "${REPO_DIR}/" "${BUILD_HOST}:${REMOTE_DIR}/"
  else
    tar -C "$REPO_DIR" \
      --exclude='.git' --exclude='bin' --exclude='obj' --exclude='build' --exclude='.gradle' --exclude='node_modules' \
      -czf - . | ssh -o BatchMode=yes "$BUILD_HOST" "tar -xzf - -C '${REMOTE_DIR}'"
  fi
}

case "$MODE" in
  dotnet-test|dotnet-build)
    sync_repo
    EXTRA_ARGS="$*"
    if [[ "$MODE" == "dotnet-test" ]]; then
      CMD="dotnet test ${EXTRA_ARGS:-*.sln} --nologo -v minimal -p:FluentAssertionsSkill=false"
    else
      CFG="${2:-Release}"
      PROJ="${1:?dotnet-build requires csproj path}"
      CMD="dotnet build '${PROJ}' -c '${CFG}' --nologo -p:FluentAssertionsSkill=false"
    fi
    ssh -o BatchMode=yes "$BUILD_HOST" \
      "docker run --rm -v '${REMOTE_DIR}:/src' -v '${CACHE_ROOT}/nuget:/root/.nuget/packages' -w /src '${DOTNET_IMAGE}' bash -lc \"${CMD}\""
    ;;
  gradle)
    sync_repo
    TASKS="${*:-test}"
    ssh -o BatchMode=yes "$BUILD_HOST" \
      "cd '${REMOTE_DIR}' && GRADLE_USER_HOME='${CACHE_ROOT}/gradle' ./gradlew ${TASKS} --build-cache --parallel"
    ;;
  *)
    echo "Unknown mode: $MODE" >&2
    exit 2
    ;;
esac

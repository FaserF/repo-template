#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Thin compatibility wrapper delegating to canonical shared/logging/faserf-log.sh.

_CEVLON_LOG_SELF_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
for _cand in \
  "${FASERF_LOG_LIB:-}" \
  "/usr/local/lib/faserf/faserf-log.sh" \
  "${_CEVLON_LOG_SELF_DIR}/../../shared/logging/faserf-log.sh"; do
  if [ -n "$_cand" ] && [ -r "$_cand" ]; then
    # shellcheck disable=SC1090
    source "$_cand"
    break
  fi
done

if declare -F faserf_log_init >/dev/null 2>&1; then
  export FASERF_LOG_COMPONENT="${CEVLON_LOG_COMPONENT:-cevlon}"
  export FASERF_LOG_LEVEL="${CEVLON_LOG_LEVEL:-${FASERF_LOG_LEVEL:-info}}"
  export FASERF_LOG_FILE="${CEVLON_LOG_FILE:-${FASERF_LOG_FILE:-}}"
  faserf_log_init "$FASERF_LOG_COMPONENT" >/dev/null 2>&1 || true

  cevlon_log_debug() { FASERF_LOG_COMPONENT="${CEVLON_LOG_COMPONENT:-cevlon}"; FASERF_LOG_LEVEL="${CEVLON_LOG_LEVEL:-$FASERF_LOG_LEVEL}"; FASERF_LOG_FILE="${CEVLON_LOG_FILE:-$FASERF_LOG_FILE}"; faserf_log_debug "$@"; }
  cevlon_log_info()  { FASERF_LOG_COMPONENT="${CEVLON_LOG_COMPONENT:-cevlon}"; FASERF_LOG_LEVEL="${CEVLON_LOG_LEVEL:-$FASERF_LOG_LEVEL}"; FASERF_LOG_FILE="${CEVLON_LOG_FILE:-$FASERF_LOG_FILE}"; faserf_log_info "$@"; }
  cevlon_log_warn()  { FASERF_LOG_COMPONENT="${CEVLON_LOG_COMPONENT:-cevlon}"; FASERF_LOG_LEVEL="${CEVLON_LOG_LEVEL:-$FASERF_LOG_LEVEL}"; FASERF_LOG_FILE="${CEVLON_LOG_FILE:-$FASERF_LOG_FILE}"; faserf_log_warning "$@"; }
  cevlon_log_error() { FASERF_LOG_COMPONENT="${CEVLON_LOG_COMPONENT:-cevlon}"; FASERF_LOG_LEVEL="${CEVLON_LOG_LEVEL:-$FASERF_LOG_LEVEL}"; FASERF_LOG_FILE="${CEVLON_LOG_FILE:-$FASERF_LOG_FILE}"; faserf_log_error "$@"; }
  cevlon_select_seat_backend() { faserf_select_seat_backend "$@"; }
else
  cevlon_log_debug() { :; }
  cevlon_log_info()  { printf '%s [cevlon][INFO] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*"; }
  cevlon_log_warn()  { printf '%s [cevlon][WARN] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*" >&2; }
  cevlon_log_error() { printf '%s [cevlon][ERROR] %s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$*" >&2; }
  cevlon_select_seat_backend() {
    if [ -n "${LIBSEAT_BACKEND:-}" ]; then printf '%s' "$LIBSEAT_BACKEND"
    elif [ -S /run/seatd.sock ]; then printf 'seatd'
    elif [ -d /run/systemd/seats ] && [ -n "$(ls -A /run/systemd/seats 2>/dev/null || true)" ]; then printf 'logind'
    elif (exec 3<>/dev/tty0) 2>/dev/null; then printf 'builtin'
    else printf 'noop'; fi
  }
fi

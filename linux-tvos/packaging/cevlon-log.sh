#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Centralized structured logging helper for Cevlon Linux TV OS & HA add-on.

CEVLON_LOG_COMPONENT="${CEVLON_LOG_COMPONENT:-cevlon}"
CEVLON_LOG_LEVEL="${CEVLON_LOG_LEVEL:-info}"
CEVLON_LOG_FILE="${CEVLON_LOG_FILE:-}"

_cevlon_level_rank() {
  case "${1,,}" in
    debug) echo 10 ;;
    info)  echo 20 ;;
    warn)  echo 30 ;;
    error) echo 40 ;;
    *)     echo 20 ;;
  esac
}

_cevlon_log_emit() {
  local level="$1"
  shift
  local msg="$*"
  local min_rank cur_rank ts line
  min_rank="$(_cevlon_level_rank "$CEVLON_LOG_LEVEL")"
  cur_rank="$(_cevlon_level_rank "$level")"
  [ "$cur_rank" -ge "$min_rank" ] || return 0
  ts="$(date -u '+%Y-%m-%dT%H:%M:%SZ')"
  line="${ts} [cevlon][${level^^}][${CEVLON_LOG_COMPONENT}] ${msg}"
  if [ "$level" = "error" ] || [ "$level" = "warn" ]; then
    printf '%s\n' "$line" >&2
  else
    printf '%s\n' "$line"
  fi
  if [ -n "$CEVLON_LOG_FILE" ]; then
    mkdir -p "$(dirname "$CEVLON_LOG_FILE")" 2>/dev/null || true
    printf '%s\n' "$line" >>"$CEVLON_LOG_FILE" 2>/dev/null || true
  fi
}

cevlon_log_debug() { _cevlon_log_emit debug "$@"; }
cevlon_log_info()  { _cevlon_log_emit info  "$@"; }
cevlon_log_warn()  { _cevlon_log_emit warn  "$@"; }
cevlon_log_error() { _cevlon_log_emit error "$@"; }

cevlon_select_seat_backend() {
  if [ -n "${LIBSEAT_BACKEND:-}" ]; then
    printf '%s' "$LIBSEAT_BACKEND"
  elif [ -S /run/seatd.sock ]; then
    printf 'seatd'
  elif [ -d /run/systemd/seats ] && [ -n "$(ls -A /run/systemd/seats 2>/dev/null || true)" ]; then
    printf 'logind'
  elif (exec 3<>/dev/tty0) 2>/dev/null; then
    printf 'builtin'
  else
    printf 'noop'
  fi
}

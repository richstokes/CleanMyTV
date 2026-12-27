#!/usr/bin/env bash
# Turn off background Wi-Fi scanning, which runs for location even with Wi-Fi off.
# Usage: scripts/privacy-settings.sh [-n]
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
if [ "${1:-}" = -n ]; then export DRY_RUN=1; fi
connect

# set_setting <namespace> <key> <value>
set_setting() {
  local old
  old="$(tv settings get "$1" "$2")"
  if [ "$old" = "$3" ]; then log "ok  $1 $2 is already $3"; return; fi
  if [ "$DRY_RUN" = 1 ]; then log "would set  $1 $2: $old -> $3"; return; fi
  # Keep the first value seen: that's the TV's original
  if ! grep -qs "^$1$TAB$2$TAB" "$STATE/settings.tsv"; then
    remember settings.tsv "$1$TAB$2$TAB$old"
  fi
  tv settings put "$1" "$2" "$3"
  [ "$(tv settings get "$1" "$2")" = "$3" ] || die "could not set $1 $2"
  log "set  $1 $2: $old -> $3"
}

run() { set_setting global wifi_scan_always_enabled 0; }
with_snapshots privacy-settings run

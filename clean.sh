#!/usr/bin/env bash
# Run the whole cleanup. Safe to re-run, e.g. after a firmware update.
# Usage: ./clean.sh [-n]     -n shows what would change
. "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"
case "${1:-}" in
  '') ;;
  -n) export DRY_RUN=1 ;;
  *) die "usage: $0 [-n]" ;;
esac
connect
export TV_HOST

settings() {
  # Background Wi-Fi scanning runs for location, even with Wi-Fi off
  set_setting global wifi_scan_always_enabled 0
  # Halve animation times so menus and app switches feel quicker
  set_setting global window_animation_scale 0.5
  set_setting global transition_animation_scale 0.5
  set_setting global animator_duration_scale 0.5
}

run() {
  # shellcheck disable=SC2086
  "$ROOT/scripts/disable-group.sh" $DEFAULT_GROUPS || return 1
  settings || return 1
  "$ROOT/scripts/clear-caches.sh" || return 1
  # Nice to have, and they need a download, so a failure here doesn't matter
  "$ROOT/scripts/install-tools.sh" || log "warning: couldn't install htop and/or curl, carrying on"
}
with_snapshots clean run

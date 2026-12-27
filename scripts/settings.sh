#!/usr/bin/env bash
# Change a few Android settings. restore.sh puts the old values back.
# Usage: scripts/settings.sh [-n]
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
if [ "${1:-}" = -n ]; then export DRY_RUN=1; fi
connect

run() {
  # Background Wi-Fi scanning runs for location, even with Wi-Fi off
  set_setting global wifi_scan_always_enabled 0
  # Halve animation times so menus and app switches feel quicker
  set_setting global window_animation_scale 0.5
  set_setting global transition_animation_scale 0.5
  set_setting global animator_duration_scale 0.5
}
with_snapshots settings run

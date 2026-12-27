#!/usr/bin/env bash
# Turn off background Wi-Fi scanning, which runs for location even with Wi-Fi off.
# Usage: scripts/privacy-settings.sh [-n]
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
if [ "${1:-}" = -n ]; then export DRY_RUN=1; fi
connect

run() { set_setting global wifi_scan_always_enabled 0; }
with_snapshots privacy-settings run

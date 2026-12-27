#!/usr/bin/env bash
# Halve Android's animation times so menus and app switches feel quicker.
# Usage: scripts/faster-animations.sh [-n] [--undo]
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
undo=0
for arg in "$@"; do
  case "$arg" in
    -n) export DRY_RUN=1 ;;
    --undo) undo=1 ;;
    *) die "usage: $0 [-n] [--undo]" ;;
  esac
done
connect

run() {
  local k old
  for k in window_animation_scale transition_animation_scale animator_duration_scale; do
    if [ "$undo" = 0 ]; then set_setting global "$k" 0.5; continue; fi
    old="$(awk -F "$TAB" -v k="$k" '$1=="global" && $2==k {print $3; exit}' "$STATE/settings.tsv" 2>/dev/null || true)"
    if [ -n "$old" ]; then put_back global "$k" "$old"; else log "ok  $k was never changed"; fi
  done
}
with_snapshots faster-animations run

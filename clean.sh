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

run() {
  # shellcheck disable=SC2086
  "$ROOT/scripts/disable-group.sh" $DEFAULT_GROUPS || return 1
  "$ROOT/scripts/settings.sh" || return 1
  "$ROOT/scripts/clear-caches.sh" || return 1
  # Nice to have, and it needs a download, so a failure here doesn't matter
  "$ROOT/scripts/install-htop.sh" || log "warning: couldn't install htop, carrying on without it"
}
with_snapshots clean run

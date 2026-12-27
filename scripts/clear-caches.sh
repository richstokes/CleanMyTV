#!/usr/bin/env bash
# Clear every app's cache. Logins, settings and downloads are kept.
# Usage: scripts/clear-caches.sh [-n]
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
if [ "${1:-}" = -n ]; then export DRY_RUN=1; fi
connect

run() {
  if [ "$DRY_RUN" = 1 ]; then log "would clear all app caches"; return; fi
  # Asks for more free space than the TV has, so Android drops every cache.
  # It can exit non-zero because that target is never met.
  tv pm trim-caches 999G >/dev/null 2>&1 || true
  log "cleared app caches"
}
with_snapshots clear-caches run

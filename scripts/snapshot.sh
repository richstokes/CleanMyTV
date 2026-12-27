#!/usr/bin/env bash
# Record the TV's current state without changing it.
# Usage: scripts/snapshot.sh [name]
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"
connect
id="$(date +%Y%m%d-%H%M%S)-${1:-manual}"
snapshot "$id"
snapshot_line "$id" Now
log "Snapshot: snapshots/$TV_ID/$id"

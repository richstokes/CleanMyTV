#!/usr/bin/env bash
# Undo what the cleanup changed. Anything that was already off stays off.
# The launcher is separate: ./install-launcher.sh --remove
# Usage: ./restore.sh [-n]             undo everything
#        ./restore.sh [-n] <package>   re-enable one package
. "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"
if [ "${1:-}" = -n ]; then export DRY_RUN=1; shift; fi
only="${1:-}"
connect
[ -s "$STATE/disabled.tsv" ] || [ -s "$STATE/settings.tsv" ] ||
  die "nothing recorded for this TV in state/. By hand: adb shell pm enable <package>"

run() {
  local u p ns key old matched=0 failed=0
  if [ -s "$STATE/disabled.tsv" ]; then
    while IFS="$TAB" read -r u p; do
      [ -z "$only" ] || [ "$only" = "$p" ] || continue
      matched=1
      packages -d --user "$u" | grep -qxF "$p" || continue
      if [ "$DRY_RUN" = 1 ]; then log "would enable  $p (user $u)"; continue; fi
      tv pm enable --user "$u" "$p" >/dev/null 2>&1 || true
      if packages -d --user "$u" | grep -qxF "$p"; then
        log "FAILED   $p (user $u)"; failed=$((failed+1))
      else
        log "enabled  $p (user $u)"
      fi
    done < "$STATE/disabled.tsv"
  fi
  if [ -n "$only" ]; then
    [ "$matched" = 1 ] || die "$only was not disabled by these scripts"
  elif [ -s "$STATE/settings.tsv" ]; then
    while IFS="$TAB" read -r ns key old; do
      if [ "$DRY_RUN" = 1 ]; then log "would set  $ns $key: $old"; continue; fi
      if [ "$old" = null ]; then tv settings delete "$ns" "$key" >/dev/null
      else tv settings put "$ns" "$key" "$old"; fi
      log "set  $ns $key: $old"
    done < "$STATE/settings.tsv"
  fi
  [ "$failed" -eq 0 ]
}
with_snapshots restore run

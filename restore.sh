#!/usr/bin/env bash
# Undo what the cleanup changed. Anything that was already off stays off.
# The launcher is separate: ./install-launcher.sh --remove
# Usage: ./restore.sh [-n]             undo everything
#        ./restore.sh [-n] <name>      undo one package or setting
. "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"
if [ "${1:-}" = -n ]; then export DRY_RUN=1; shift; fi
only="${1:-}"
connect
export TV_HOST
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
  if [ -s "$STATE/settings.tsv" ]; then
    while IFS="$TAB" read -r ns key old; do
      [ -z "$only" ] || [ "$only" = "$key" ] || continue
      matched=1
      put_back "$ns" "$key" "$old"
    done < "$STATE/settings.tsv"
  fi
  if [ -z "$only" ]; then
    "$ROOT/scripts/install-tools.sh" --remove || log "warning: couldn't remove htop and/or curl"
  fi
  [ -z "$only" ] || [ "$matched" = 1 ] || die "$only was not changed by these scripts"
  [ "$failed" -eq 0 ]
}
with_snapshots restore run

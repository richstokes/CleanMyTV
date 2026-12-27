#!/usr/bin/env bash
# Disable every package in one or more groups (packages/<group>.txt).
# Usage: scripts/disable-group.sh [-n] <group>...
. "$(dirname "${BASH_SOURCE[0]}")/../lib/common.sh"

if [ "${1:-}" = -n ]; then export DRY_RUN=1; shift; fi
[ $# -gt 0 ] || die "usage: $0 [-n] <group>...  (groups: $DEFAULT_GROUPS optional)"

# Check every list before touching anything
for g in "$@"; do
  names="$(read_group "$g")"
  if bad="$(printf '%s\n' "$names" | grep -E "$PROTECTED")"; then
    die "packages/$g.txt lists protected package(s): $bad"
  fi
done
connect

run() {
  local g u p installed disabled changed=0 already=0 failed=0
  for u in $(users); do
    installed="$(packages --user "$u")"
    disabled="$(packages -d --user "$u")"
    for g in "$@"; do
      for p in $(read_group "$g"); do
        printf '%s\n' "$installed" | grep -qxF "$p" || continue
        if printf '%s\n' "$disabled" | grep -qxF "$p"; then already=$((already+1)); continue; fi
        if [ "$DRY_RUN" = 1 ]; then
          log "would disable  $p (user $u)"; changed=$((changed+1)); continue
        fi
        # Written first, so an interrupted run can still be restored
        remember disabled.tsv "$u$TAB$p"
        tv pm disable-user --user "$u" "$p" >/dev/null 2>&1 || true
        if packages -d --user "$u" | grep -qxF "$p"; then
          log "disabled  $p (user $u)"; changed=$((changed+1))
        else
          log "FAILED    $p (user $u)"; failed=$((failed+1))
        fi
      done
    done
  done
  log "$*: $changed changed, $already already disabled, $failed failed"
  [ "$failed" -eq 0 ]
}

with_snapshots "disable-$(printf '%s-' "$@" | sed 's/-$//')" run "$@"

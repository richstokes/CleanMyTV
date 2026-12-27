# Shared helpers. Source this, don't run it. Works with macOS's bash 3.2.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TAB="$(printf '\t')"
DEFAULT_GROUPS="tracking promos store-demo business bravia-cam background"
DRY_RUN="${DRY_RUN:-0}"

# Never disable these, whatever a list says. Losing one can cost you Wi-Fi,
# HDMI inputs, the home screen, or a bootable TV.
PROTECTED='^(android|com\.android\.(systemui|shell|vending|bluetooth|tv\.settings|providers\..*|networkstack.*|permissioncontroller)|com\.google\.android\.(gms|gsf|webview|packageinstaller|permissioncontroller|tungsten\.setupwraith|apps\.tv\.launcherx|inputmethod\.latin|ext\..*|overlay\..*)|com\.mediatek\..*|mtktvapi\.agent|com\.sony\.dtv\.(tvinput\..*|tvx|settings.*|sonysystemservice|sonyvendorservice|systemupdate|update|networksettings|sensingfusionservice))$'

log()  { printf '%s\n' "$*"; }
die()  { printf 'error: %s\n' "$*" >&2; exit 1; }

# stdin is closed so adb can't swallow the input of a surrounding loop
tv() { adb -s "$TV" shell "$@" </dev/null | tr -d '\r'; }

connect() {
  command -v adb >/dev/null || die "adb not found. brew install --cask android-platform-tools"
  if [ -z "${TV_HOST:-}" ] && [ -f "$ROOT/.env" ]; then
    # shellcheck disable=SC1091
    . "$ROOT/.env"
  fi
  [ -n "${TV_HOST:-}" ] || die "set TV_HOST, or copy .env.example to .env"
  case "$TV_HOST" in *:*) TV="$TV_HOST" ;; *) TV="$TV_HOST:5555" ;; esac
  if [ "$(adb -s "$TV" get-state 2>/dev/null </dev/null || true)" != device ]; then
    adb connect "$TV" >/dev/null </dev/null || true
  fi
  [ "$(adb -s "$TV" get-state 2>/dev/null </dev/null || true)" = device ] ||
    die "can't reach $TV. Is the TV on, with USB debugging enabled and this computer allowed?"
  # State is kept per TV, keyed by a hash so the serial number isn't written out
  TV_ID="$(tv getprop ro.serialno | shasum | cut -c1-10)"
  STATE="$ROOT/state/$TV_ID"
  SNAPS="$ROOT/snapshots/$TV_ID"
}

users() { tv pm list users | sed -n 's/.*UserInfo{\([0-9]*\):.*/\1/p'; }
packages() { tv pm list packages "$@" | sed -n 's/^package://p' | sort; }

# Print package names from a list file, minus comments and descriptions
read_group() {
  local f="$ROOT/packages/$1.txt"
  [ -f "$f" ] || die "no such group: $1 (see packages/)"
  sed -e 's/[#|].*//' -e 's/[[:space:]]//g' "$f" | grep -v '^$'
}

# Append a line to a state file once
remember() {
  mkdir -p "$STATE"
  touch "$STATE/$1"
  grep -qxF -- "$2" "$STATE/$1" || printf '%s\n' "$2" >> "$STATE/$1"
}

# set_setting <namespace> <key> <value>
set_setting() {
  local old
  old="$(tv settings get "$1" "$2")"
  if [ "$old" = "$3" ]; then log "ok  $1 $2 is already $3"; return; fi
  if [ "$DRY_RUN" = 1 ]; then log "would set  $1 $2: $old -> $3"; return; fi
  # Keep the first value seen: that's the TV's original
  if ! grep -qs "^$1$TAB$2$TAB" "$STATE/settings.tsv"; then
    remember settings.tsv "$1$TAB$2$TAB$old"
  fi
  tv settings put "$1" "$2" "$3"
  [ "$(tv settings get "$1" "$2")" = "$3" ] || die "could not set $1 $2"
  log "set  $1 $2: $old -> $3"
}

# put_back <namespace> <key> <old value>. "null" means it was never set.
put_back() {
  if [ "$DRY_RUN" = 1 ]; then log "would set  $1 $2: $3"; return; fi
  if [ "$3" = null ]; then tv settings delete "$1" "$2" >/dev/null
  else tv settings put "$1" "$2" "$3"; fi
  log "set  $1 $2: $3"
}

snapshot() {
  local dir u
  dir="$SNAPS/$1"
  mkdir -p "$dir"
  for u in $(users); do
    packages --user "$u" > "$dir/packages-user$u.txt"
    packages -d --user "$u" > "$dir/disabled-user$u.txt"
  done
  tv settings get global wifi_scan_always_enabled > "$dir/wifi-scan.txt"
  tv settings list global | grep -E '^(window_animation|transition_animation|animator_duration)_scale=' > "$dir/animations.txt" || true
  tv cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c android.intent.category.HOME | tail -1 > "$dir/home.txt"
  tv settings get secure screensaver_components > "$dir/screensaver.txt"
  tv settings get secure enabled_accessibility_services > "$dir/accessibility.txt"
  tv ps -A -o NAME | grep -E '^[a-z][a-zA-Z0-9_]*(\.[a-zA-Z0-9_]+)+(:.*)?$' |
    grep -v '@' | sort -u > "$dir/processes.txt" || true
  tv cat /proc/meminfo > "$dir/meminfo.txt"
  tv df -k /data > "$dir/storage.txt"
  tv getprop ro.build.display.id > "$dir/firmware.txt"
}

snapshot_line() {
  local d="$SNAPS/$1"
  printf '%-7s %4s disabled, %3s app processes, %5s MB RAM available, %5s MB storage free\n' \
    "$2" "$(wc -l < "$d/disabled-user0.txt" | tr -d ' ')" \
    "$(wc -l < "$d/processes.txt" | tr -d ' ')" \
    "$(awk '/MemAvailable/{print int($2/1024)}' "$d/meminfo.txt")" \
    "$(awk 'NR==2{print int($4/1024)}' "$d/storage.txt")"
}

# with_snapshots <name> <command...>: snapshot, run, snapshot, compare.
# When clean.sh calls the other scripts, only the outer run takes snapshots.
with_snapshots() {
  local name="$1" id rc=0
  shift
  if [ "$DRY_RUN" = 1 ] || [ -n "${IN_SNAPSHOT:-}" ]; then "$@"; return; fi
  id="$(date +%Y%m%d-%H%M%S)-$name"
  export IN_SNAPSHOT=1
  snapshot "$id/before"
  "$@" || rc=$?
  snapshot "$id/after"
  diff -ru "$SNAPS/$id/before" "$SNAPS/$id/after" > "$SNAPS/$id/changes.diff" || true
  log ""
  snapshot_line "$id/before" Before
  snapshot_line "$id/after" After
  log "Snapshot: snapshots/$TV_ID/$id"
  return "$rc"
}

#!/usr/bin/env bash
# Build the launcher and make it the TV's home screen and screensaver. Safe to re-run: it only
# reinstalls when something changed, and repairs anything that got lost.
# Usage: ./install-launcher.sh            install, update or repair
#        ./install-launcher.sh --remove   go back to Google's home screen and
#                                         your old screensaver
. "$(dirname "${BASH_SOURCE[0]}")/lib/common.sh"
APP=com.cleanmytv.launcher
HOME_SCREEN="$APP/.HomeActivity"
SERVICE="$APP/$APP.HomeService"
DREAM="$APP/.ClockDream"
MUSIC="$APP/$APP.MusicService"
STOCK=com.google.android.apps.tv.launcherx
WIZARD=com.google.android.tungsten.setupwraith
APK="$ROOT/launcher/build/launcher.apk"
case "${1:-}" in ''|--remove) ;; *) die "usage: $0 [--remove]" ;; esac
connect

services() { tv settings get secure enabled_accessibility_services | sed 's/^null$//'; }
# Other enabled services, without ours
other_services() { services | tr ':' '\n' | grep -vF "$APP/" | grep -v '^$' | paste -sd: - || true; }
set_services() {
  if [ -n "$1" ]; then tv settings put secure enabled_accessibility_services "$1"
  else tv settings delete secure enabled_accessibility_services >/dev/null; fi
}
installed_version() { tv dumpsys package "$APP" | sed -n 's/^ *versionName=//p' | head -1; }
service_running() { tv dumpsys activity services "$APP" | grep -q 'ServiceRecord.*HomeService'; }
# Not "dumpsys window": after an app hangs, that also prints an old copy of the focus
on_screen() { tv dumpsys activity activities | sed -n 's/^  ResumedActivity: //p'; }
in_front() { on_screen | grep -qF "$APP/"; }
wait_for() { local i; for i in 1 2 3 4 5 6 7 8 9 10; do if "$@"; then return 0; fi; sleep 1; done; return 1; }

screensaver() { tv settings get secure screensaver_components; }
set_screensaver() {
  local old
  old="$(screensaver)"
  if [ "$old" = "$DREAM" ]; then log "ok  screensaver is already set"; return; fi
  mkdir -p "$STATE"
  printf '%s\n' "$old" > "$STATE/old-screensaver"
  tv settings put secure screensaver_components "$DREAM"
  [ "$(screensaver)" = "$DREAM" ] || die "could not set the screensaver"
  log "set the screensaver"
}
restore_screensaver() {
  local old
  [ "$(screensaver)" = "$DREAM" ] || return 0
  old="$(cat "$STATE/old-screensaver" 2>/dev/null || tv settings get secure screensaver_default_component)"
  if [ -z "$old" ] || [ "$old" = null ]; then tv settings delete secure screensaver_components >/dev/null
  else tv settings put secure screensaver_components "$old"; fi
  log "put back the old screensaver"
}

music_allowed() { tv settings get secure enabled_notification_listeners | tr ':' '\n' | grep -qxF "$MUSIC"; }
music_on() {
  if music_allowed; then log "ok  the screensaver already waits for Spotify"; return; fi
  tv cmd notification allow_listener "$MUSIC" >/dev/null
  wait_for music_allowed || die "could not let the launcher see when Spotify is playing"
  log "the screensaver now waits for Spotify"
}

is_off() { packages -d --user 0 | grep -qxF "$1"; }
home_app() {
  tv cmd package resolve-activity --brief -a android.intent.action.MAIN \
    -c android.intent.category.HOME | tail -1
}
# Whoever saved the Wi-Fi network in use. Android deletes it if they're disabled.
wifi_owner() {
  local id
  id="$(tv cmd wifi status | sed -n 's/.*Net ID: \([0-9]*\).*/\1/p' | head -1)"
  [ -n "$id" ] || return 0
  tv dumpsys wifi | awk -v want="ID: $id SSID" '/ID: [0-9]+ SSID/{on=index($0,want)} on' |
    sed -n 's/.*cname=\([^ :]*\).*/\1/p' | head -1
}
online() { tv ping -c 1 -W 3 www.google.com | grep -q 'bytes from'; }
stock_on() {
  # Launcher first, or the setup app's recovery screen takes Home
  local p
  for p in "$STOCK" "$WIZARD"; do
    if grep -qsxF "$p" "$STATE/launcher-disabled"; then tv pm enable --user 0 "$p" >/dev/null 2>&1 || true; fi
  done
  rm -f "$STATE/launcher-disabled"
}

# Turn Google's launcher off so ours is the real home screen. The setup app has to
# go too, as it's next in line for Home. If that isn't safe, HomeService still
# redirects Home, and Google's launcher carries on in the background.
stock_off() {
  local owner p
  if is_off "$STOCK" && is_off "$WIZARD"; then log "ok  Google's launcher is already off"; return; fi
  owner="$(wifi_owner)"
  if [ -z "$owner" ] && ! tv ip route | grep -q 'dev eth'; then
    log "leaving Google's launcher on: can't tell who saved this Wi-Fi network"; return
  fi
  if [ "$owner" = "$WIZARD" ]; then
    log "leaving Google's launcher on: turning it off would forget your Wi-Fi network."
    log "  Forget and re-join the network in the TV's settings, then run this again"
    return
  fi
  for p in "$WIZARD" "$STOCK"; do
    is_off "$p" && continue
    remember launcher-disabled "$p"
    tv pm disable-user --user 0 "$p" >/dev/null 2>&1 || true
  done
  sleep 3
  case "$(home_app)" in "$APP"/*) ;; *) stock_on; die "Home didn't move to the launcher, so Google's is back on" ;; esac
  wait_for online || { stock_on; die "the TV went offline, so Google's launcher is back on"; }
  log "turned off Google's launcher"
}

# Start from our screen, since Google's only announces itself when it newly appears.
# The first try can miss if the service has only just been turned on.
home_works() {
  tv am start -n "$HOME_SCREEN" >/dev/null 2>&1
  sleep 1
  tv am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1
  sleep 2
  in_front
}

put_apk() {
  local out
  out="$(adb -s "$TV" install -r "$APK" 2>&1 </dev/null)" && return
  case "$out" in
    *UPDATE_INCOMPATIBLE*)
      log "signed with a different key, so replacing the old copy"
      adb -s "$TV" uninstall "$APP" >/dev/null </dev/null
      adb -s "$TV" install "$APK" >/dev/null </dev/null ;;
    *) die "install failed: $out" ;;
  esac
}

install() {
  local want others at_home=0
  # Updating closes the launcher and reveals the last app used, so look first
  if on_screen | grep -qE "$APP/|launcherx/|com.android.tv.settings/"; then at_home=1; fi
  want="$("$ROOT/launcher/version.sh")"
  if [ "$(installed_version)" = "$want" ]; then
    log "ok  launcher $want is already installed"
  else
    if [ "$(cat "$ROOT/launcher/build/version" 2>/dev/null || true)" != "$want" ]; then
      "$ROOT/launcher/build.sh" || die "build failed"
      printf '%s\n' "$want" > "$ROOT/launcher/build/version"
    fi
    put_apk
    [ "$(installed_version)" = "$want" ] || die "the TV doesn't have the new version"
    log "installed launcher $want"
  fi

  if services | tr ':' '\n' | grep -qxF "$SERVICE" && wait_for service_running; then
    log "ok  Home button service is already on"
  else
    others="$(other_services)"
    set_services "$others"
    set_services "${others:+$others:}$SERVICE"
    tv settings put secure accessibility_enabled 1
    wait_for service_running || die "the Home button service didn't start. Reboot the TV and re-run"
    log "turned on the Home button service"
  fi

  set_screensaver
  music_on
  stock_off

  # The real check: ask for Google's home screen and see whether ours takes over.
  # Skipped if someone may be watching something.
  if [ "$at_home" = 1 ]; then
    wait_for home_works || die "Home still goes somewhere else"
    log "ok  Home opens the launcher"
  else
    log "an app is open on the TV, so press Home on the remote to check"
  fi
}

remove() {
  local at_home=0
  if in_front; then at_home=1; fi
  restore_screensaver
  if music_allowed; then tv cmd notification disallow_listener "$MUSIC" >/dev/null; fi
  if [ -s "$STATE/launcher-disabled" ]; then
    stock_on
    log "turned Google's launcher back on"
  fi
  if services | grep -qF "$APP/"; then
    set_services "$(other_services)"
    log "turned off the Home button service"
  fi
  if [ -n "$(installed_version)" ]; then
    adb -s "$TV" uninstall "$APP" >/dev/null </dev/null || die "uninstall failed"
    log "removed the launcher"
  fi
  if [ "$at_home" = 1 ]; then
    tv am start -a android.intent.action.MAIN -c android.intent.category.HOME >/dev/null 2>&1
  fi
  log "Home is back to Google's launcher"
}

if [ "${1:-}" = --remove ]; then with_snapshots remove-launcher remove
else with_snapshots install-launcher install; fi

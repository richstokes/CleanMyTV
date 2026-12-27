# CleanMyTV

Scripts to strip tracking, promos and junk background services from a Sony Bravia running Google TV, over adb. Nothing is uninstalled. Packages get disabled, and everything can be put back.

Built for and tested on one TV: a BRAVIA 4K VH21 (US) on Android 12. Other Bravias share a lot of these packages, but do a dry run and read the lists first.

## Setup

1. On the TV: Settings > System > About, press OK on the build number 7 times. Then turn on USB debugging in System > Developer options
2. `brew install --cask android-platform-tools`
3. `cp .env.example .env` and set your TV's IP
4. Run `scripts/snapshot.sh` and accept the prompt on the TV. You may need to run it a second time

## Usage

```bash
./clean.sh -n     # show what would change
./clean.sh        # do it
./restore.sh      # undo it
```

`clean.sh` is idempotent. Re-run it after a firmware update and it only touches whatever came back.

Reboot the TV afterwards with `adb reboot`.

| Script | What it does |
|---|---|
| `clean.sh` | Everything below except the `optional` group |
| `scripts/disable-group.sh <group>...` | Disable one or more groups from `packages/` |
| `scripts/privacy-settings.sh` | Turn off background Wi-Fi scanning |
| `scripts/clear-caches.sh` | Clear all app caches. Logins and settings are kept |
| `scripts/snapshot.sh` | Record the TV's state without changing it |
| `restore.sh [package]` | Undo everything, or just one package |

All of them except `snapshot.sh` take `-n` for a dry run.

## Groups

| Group | What goes |
|---|---|
| `tracking` | Samba TV, Sony diagnostics upload and remote support agent, Google feedback |
| `promos` | Sony promos, Sony Select, Sony tab app, preinstall list |
| `store-demo` | Shop floor demo mode |
| `business` | Hotel mode, signage and pro settings |
| `bravia-cam` | Gesture control, distance alert, camera settings |
| `background` | Sony cloud control, decor screens, printing, calendar sync |
| `optional` | DLNA, and cable box control with the Sony remote. Not run by default |

To keep something, comment out its line in `packages/<group>.txt`.

Of note is that `background` stops Sony's cloud from controlling the TV, which I think includes the Bravia Connect app and smart speaker control. `business` removes the IP control settings page, which some home automation setups need.

## Snapshots and restore

Each run saves a before/after snapshot and a diff to `snapshots/`. What the scripts changed is logged in `state/`, and `restore.sh` works from that. Packages that shipped disabled stay disabled. Both folders are per TV and gitignored. Don't delete `state/` if you want to be able to undo things.

## What this doesn't fix

- Ads on the Google TV home screen, and its Sony tab. Those come from Google's launcher. Try Apps only mode in the TV's account settings, or a different launcher
- Ads inside apps
- The advertising ID, which has to be reset or deleted on the TV under Settings > Privacy > Ads

## Be careful with

- `com.google.android.tungsten.setupwraith` looks like junk but can own your saved Wi-Fi network. Disable it and you may lose Wi-Fi, and adb with it. The scripts refuse to touch it, along with other core packages
- USB debugging leaves adb listening on your network. Turn it off when you're done

[cleanyourtv](https://github.com/gathin23/cleanyourtv) was the inspiration.

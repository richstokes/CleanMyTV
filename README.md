# CleanMyTV

Scripts to strip tracking, promos and junk background services from a Sony Bravia running Google TV, over adb. Nothing is uninstalled. Packages get disabled, and everything can be put back.

There's also a clean ad-free home screen and screensaver to replace Google's.

![The home screen: eight app tiles in two rows, with a clock and three small buttons](docs/launcher.png)

<p>
  <img src="docs/launcher-glow.png" width="32%" alt="The same home screen with the Glow background: soft pools of color">
  <img src="docs/launcher-contours.png" width="32%" alt="With the Contours background: thin contour lines">
  <img src="docs/launcher-life.png" width="32%" alt="With the Life background: Conway's Game of Life in neon squares">
  <img src="docs/launcher-caustics.png" width="32%" alt="With the Caustics background: sunlight rippling over the sea bed">
  <img src="docs/launcher-fireplace.png" width="32%" alt="With the Fireplace background: a log fire in the dark">
  <img src="docs/launcher-galaxy.png" width="32%" alt="With the Galaxy background: flying through clouds of gas and stars">
</p>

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
| `clean.sh` | The whole cleanup: runs the next two (minus the `optional` group), turns off background Wi-Fi scanning and halves animation times so menus feel quicker |
| `scripts/disable-group.sh <group>...` | Disable one or more groups from `packages/` |
| `scripts/clear-caches.sh` | Clear all app caches. Logins and settings are kept |
| `scripts/snapshot.sh` | Record the TV's state without changing it |
| `restore.sh [name]` | Undo everything, or just one package or setting |

All of them except `snapshot.sh` take `-n` for a dry run.

## Home screen

```bash
./install-launcher.sh            # install, update or repair
./install-launcher.sh --remove   # back to Google's home screen and your old screensaver
```

Up to eight apps, the time and date, and buttons for inputs, all apps and settings. It has no network access, and uses each app's own artwork from the TV.

### Backgrounds

Seven of them, all moving. Hold Home on the remote for the launcher's options and pick one. Holding OK on the settings button opens the same options.

Random, at the end of the list, switches to a different one each time the TV wakes from standby or the launcher starts.

| Background | What it is | Colors |
|---|---|---|
| Ribbons | Two bands of light that ripple | Follow the time of day |
| Glow | Soft pools of color that drift and merge | Follow the time of day |
| Contours | The contour lines of a slowly shifting landscape | Follow the time of day |
| Life | Conway's Game of Life in neon squares, from a new random board each time | Its own |
| Caustics | A swim along the sea bed, with sunlight rippling over the sand | Its own |
| Fireplace | A log fire in the dark, with embers under it and sparks coming off | Its own |
| Galaxy | A flight through the Milky Way, with gas clouds and stars going past | Its own |

### Screensaver

- A dim version of whichever background you picked, with a drifting clock
- Everything moves slowly so nothing burns in
- Starts after whatever idle time the TV is already set to
- Stays away while Spotify is playing on screen. Once you pause or go back to the home screen, the idle time starts again

### Arranging apps

- Hold OK on an app to move, replace or remove it
- With fewer than eight there's a + tile for adding one
- Hold OK in the all apps list to put an app on the home screen, take it off or uninstall it
- It starts with the apps in `launcher/res/values/apps.xml`, minus any the TV doesn't have. Once you change something on the TV, its own list is used and that file is ignored

### Building

Needs a JDK (17+) and the Android SDK, but not Gradle:

```bash
sdkmanager "build-tools;35.0.1" "platforms;android-35"
```

`launcher/signing.keystore` is created on first build and gitignored. If you lose it the installer just replaces the app, which holds no data.

### What the installer changes

Google's launcher claims Home at a priority normal apps can't match, and Google's setup app (`setupwraith`) is next in line. So the installer turns both off, which frees ~100 MB of RAM and means Google's home screen never loads. `--remove` turns them back on. `restore.sh` doesn't touch the launcher, so use `--remove` for that.

- Android forgets any Wi-Fi network the setup app saved when it's turned off, and `--remove` doesn't bring it back. The installer checks first: if that would include the network you're using, it leaves both apps on and tells you
- With both left on, the launcher still works. You may see Google's screen for a moment at boot, and it doesn't save any RAM
- Google's launcher also handled the remote's Settings button, so an accessibility service in the app does that now, along with Home. It ignores other buttons and can't read the screen
- Android only lets apps with notification access see what's playing, so the launcher gets that to spot Spotify. It filters out every type of notification
- Holding Home no longer opens Google's quick settings
- Casting and the remote's buttons still work on the TV this was built for. Some people report casting stops working with the setup app off, so check it on yours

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

- Ads on Google's own home screen, and its Sony tab. Use the home screen above so you don't see them
- Ads inside apps
- The advertising ID, which has to be reset or deleted on the TV under Settings > Privacy > Ads

## Be careful with

- `com.google.android.tungsten.setupwraith` looks like junk but can own your saved Wi-Fi network. Disable it and you may lose Wi-Fi, and adb with it. Only `install-launcher.sh` touches it, after checking
- USB debugging leaves adb listening on your network. Turn it off when you're done

[cleanyourtv](https://github.com/gathin23/cleanyourtv) was the inspiration.

## License

[MIT](LICENSE)

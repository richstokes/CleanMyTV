# Notes for agents

README.md covers what the scripts do and how to run them. This is what it doesn't say.

## Workflow

- Commit and push straight to `main` as you go. No branches or PRs
- The repo is public. Never commit the TV's IP, serial, Wi-Fi name, account names, `.env`, `state/`, `snapshots/` or `launcher/signing.keystore`
- When you change how the launcher looks, replace `docs/launcher.png` (command below) and check it shows nothing personal. That one shows Ribbons. `docs/launcher-glow.png`, `-contours.png`, `-life.png`, `-caustics.png`, `-fireplace.png` and `-galaxy.png` are the same shot with each other background, 640 wide. Put the background back to what it was afterwards
- Keep scripts idempotent, reversible and compatible with macOS bash 3.2
- Don't delete `state/`. `restore.sh` depends on it
- In a git worktree, link `.env`, `state`, `snapshots` and `launcher/signing.keystore` from the main checkout before building or installing anything. `build.sh` makes a new key when there isn't one, and installing a build signed with a different key replaces the app, which wipes the tiles and background chosen on the TV

## Connecting

- `adb` comes from Homebrew. The TV's address is in `.env` (gitignored) as `TV_HOST`, port 5555
- `. ./.env && adb connect "$TV_HOST:5555"`, then use `adb -s "$TV_HOST:5555" ...`
- If it won't connect, USB debugging is probably off. Ask the user to turn it on in Settings > System > Developer options, and accept the prompt on the TV
- Someone may be watching. Check what's open before sending keys or rebooting: `adb shell dumpsys activity activities | grep '^  ResumedActivity'`

## The TV

- Sony BRAVIA 4K VH21 (US), Google TV on Android 12 (API 31), 32-bit ARM, 3 GB RAM
- `/data` is only 4 GB and was 99% full before the cleanup
- UI is 1920x1080 at 320 dpi, so 960x540 dp
- There's a second Android user (10), so package changes loop over all users
- No root. Extra command line tools can go in `/data/local/tmp`, like htop does
- Load average sits around 40 even when the CPU is mostly idle. Go by CPU use
- `com.android.statementservice` crashes after boot. It did before we touched anything

## Don't break these

- Google's launcher (`com.google.android.apps.tv.launcherx`) and setup app (`com.google.android.tungsten.setupwraith`) are both off, via `install-launcher.sh`. Only change them together, through that script
- Off: setup app first, then launcher. On: the other way round. With only the launcher off, Home goes to the setup app's recovery screen. `set-home-activity` does nothing while either is on
- Disabling the setup app deletes Wi-Fi networks it saved. This TV's current network was saved by Android itself, so it's safe here. If Wi-Fi is ever set up again, check who owns it first (`wifi_owner` in the script)
- Disabling `com.sony.dtv.launcherxcustomizer` doesn't remove the Sony tab from Google's home screen. Already tried
- `com.sony.dtv.sensingfusionservice` is started by Sony's core system service, so it stays

## Launcher

- Plain Java in `launcher/`, no Gradle or libraries. Built with JDK 17 and the SDK in `~/Library/Android/sdk`
- The version is a hash of the source, which is how the installer knows whether to rebuild
- `HomeService` handles the remote's Home and Settings buttons. It also redirects Home on TVs where Google's launcher has to stay on
- `HomeService` ignores Google's launcher for 10 seconds after an app is opened. Its events can arrive late and used to pull people back out of apps
- The backgrounds (`Backdrop`) are OpenGL ES 2 shaders on a `GLSurfaceView`. Soft ones are drawn at 960x540 and scaled up, Contours, Life, Caustics and Galaxy at full size. All seven hold 60fps on this TV. Fireplace hasn't been tried at full size since it became a scene
- Caustics, Fireplace and Galaxy are 3D scenes. The other four are one fragment shader each
- Life's game is played in Java on a 64x64 board, 4 generations a second, and handed to its shader as four small textures: the last generation and this one, and a blurred copy of each for the glow. The board is made again, at random, whenever the surface is, which includes coming back from an app
- Caustics draws its light as a 300x170 grid of triangles pushed around in the vertex shader, once per color, into a 512x512 texture that repeats. The sea bed and the shafts of light both read from it. Fireplace draws its flames into a 512x512 texture too, then puts them among the logs and uses the texture's mipmaps for the glow
- Galaxy is about 900 cloud sprites and 13,000 stars, all placed in the vertex shaders. Its clouds are drawn into a 480x270 texture first, because at 640x360 about 1 frame in 10 came late
- Noise read through `n()` in the shaders snaps to a grid, which shows up as squares once it's thresholded or stretched. Use `soft()` for anything with hard edges, like embers and bark
- `MusicService` holds a screen wake lock while Spotify's media session is playing and it's on screen, which is what keeps the screensaver off. It's a notification listener only because Android wants that before it shows an app other apps' sessions. `dumpsys power | grep CleanMyTV` shows whether the lock is held. It works out what's on screen from `HomeActivity` starting, stopping and opening apps, so an app opened some other way (voice, cast) isn't noticed
- With Random picked, the background changes when the screen goes off (`ACTION_SCREEN_OFF`), so the new one is already up when the TV wakes, and again whenever `HomeActivity` is created. `KEYCODE_SLEEP` then `KEYCODE_WAKEUP` tests it
- Shaders don't get the time. `Backdrop` works out anything that moves and passes it in already wrapped to a small range, because uptime in seconds is too big for smooth float arithmetic on the GPU
- That surface sits behind the window, and Android drops any part of the window with no view over it. Views that move over a bare patch get cut off, so keep a full-screen view above the backdrop (the scrim on the home screen, a blank view in the screensaver)
- `apps.xml` is only the starting set. Once tiles are changed on the TV, the saved list there wins, so editing the file does nothing on this TV. `--remove` then a fresh install resets it
- The user arranges their own tiles. Take a screenshot before testing and put the order back after

Testing gotchas:

- Open the options that holding Home shows with `adb shell am start -n com.cleanmytv.launcher/.HomeActivity -a com.cleanmytv.launcher.OPTIONS`
- Start the screensaver with `adb shell am start -n com.android.systemui/.Somnambulator`, stop it with `adb shell input keyevent KEYCODE_WAKEUP`
- `adb shell input keyevent` skips the service's key handling. Only the real remote tests the Home and Settings buttons, so ask the user
- Hold OK with `adb shell input keyevent --longpress KEYCODE_DPAD_CENTER`. It only just lasts long enough and sometimes counts as a normal press
- `am force-stop` on the launcher makes Android turn `HomeService` off. Run `install-launcher.sh` afterwards to turn it back on
- Don't use `mCurrentFocus` from `dumpsys window`. After an app hangs it also prints a stale copy. Use `ResumedActivity` as above
- `uiautomator` suspends accessibility services while it runs, so `HomeService` won't respond
- Wait a minute or so after a reboot. The TV is slow and apps can look like they didn't open

Screenshot, with the launcher on screen:

```bash
. ./.env && adb -s "$TV_HOST:5555" exec-out screencap -p > docs/launcher.png && sips -Z 1280 docs/launcher.png
```

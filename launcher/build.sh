#!/usr/bin/env bash
# Build launcher/build/launcher.apk. Needs a JDK and the Android SDK, no Gradle.
# Usage: launcher/build.sh
set -euo pipefail
cd "$(dirname "$0")"
die() { printf 'error: %s\n' "$*" >&2; exit 1; }

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
command -v javac >/dev/null || die "javac not found, install a JDK (17 or newer)"
BT="$(ls -d "$SDK"/build-tools/* 2>/dev/null | sort -V | tail -1)"
JAR="$(ls "$SDK"/platforms/android-*/android.jar 2>/dev/null | sort -V | tail -1)"
[ -n "$BT" ] && [ -n "$JAR" ] ||
  die "Android SDK not found in $SDK. Try: sdkmanager 'build-tools;35.0.1' 'platforms;android-35'"

# Updates only install over a copy signed with the same key, so this is kept.
KEY=signing.keystore
[ -f "$KEY" ] || keytool -genkeypair -keystore "$KEY" -storepass android -keypass android \
  -alias launcher -keyalg RSA -keysize 2048 -validity 10950 -dname "CN=CleanMyTV" 2>/dev/null

rm -rf build
mkdir -p build/gen build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link build/res.zip -I "$JAR" --manifest AndroidManifest.xml --java build/gen \
  --min-sdk-version 28 --target-sdk-version 31 \
  --version-code 1 --version-name "$(./version.sh)" -o build/unsigned.apk
find src build/gen -name '*.java' > build/sources.txt
javac -nowarn -Xlint:-options -source 11 -target 11 -classpath "$JAR" -d build/classes @build/sources.txt
find build/classes -name '*.class' -exec "$BT/d8" --release --min-api 28 --lib "$JAR" --output build/dex {} +
(cd build/dex && zip -q ../unsigned.apk classes.dex)
"$BT/zipalign" -f 4 build/unsigned.apk build/aligned.apk
"$BT/apksigner" sign --ks "$KEY" --ks-pass pass:android --out build/launcher.apk build/aligned.apk

#!/bin/sh
# Runs the sample on a connected Android device or emulator: export, sign, verify, import, delete.
# d8 can warn that the Kotlin metadata is too new. The warnings go to d8.log. They do no harm.
# Set ANDROID_HOME to the Android SDK. Set ANDROID_SERIAL when more than one device is connected.
set -eu
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
adb="$ANDROID_HOME/platform-tools/adb"
latest() { ls -d "$ANDROID_HOME/$1"/* | sort -V | tail -1; }
out=build/android-smoke
device=/data/local/tmp/portable-memory

./gradlew -q :sample:installDist
rm -rf "$out" && mkdir -p "$out"
"$(latest build-tools)/d8" --min-api 26 --lib "$(latest platforms)/android.jar" \
    --output "$out/smoke.zip" sample/build/install/sample/lib/*.jar 2> "$out/d8.log" ||
    { cat "$out/d8.log"; exit 1; }

"$adb" shell "rm -rf $device && mkdir -p $device/tmp"
"$adb" push "$out/smoke.zip" "$device/smoke.zip"
echo "Android API $("$adb" shell getprop ro.build.version.sdk)"
"$adb" shell "ANDROID_DATA=$device dalvikvm -Djava.io.tmpdir=$device/tmp -cp $device/smoke.zip MainKt && echo PASSED" |
    tee "$out/log.txt"
"$adb" shell "rm -rf $device"
grep -q '^PASSED' "$out/log.txt"

#!/usr/bin/env bash
set -eu -o pipefail
export PATH="$ANDROID_HOME/emulator:$ANDROID_HOME/platform-tools:$ANDROID_HOME/cmdline-tools/latest/bin:$PATH"
android=$(find "$ANDROID_HOME/platforms" -name android.jar | sort -V | tail -1)
d8=$(find "$ANDROID_HOME/build-tools" -name d8 -type f | sort -V | tail -1)
mkdir -p out/check out/smoke
javac -encoding UTF-8 --release 8 -cp "$android:out/plugin:out/bridge" -d out/check am-pcs/android-check/*.java
jar cf out/check.jar -C out/check . -C out/bridge org/pcs/ambridge/Snapshot.class -C out/bridge org/pcs/ambridge/Schema.class -C out/bridge 'org/pcs/ambridge/Schema$Match.class'
"$d8" --release --min-api 28 --lib "$android" --classpath out/api.jar --output out/smoke out/check.jar out/plugin.jar
echo "Preparing Android 16 on disposable runner"
sdkmanager "emulator" "system-images;android-36;google_apis;x86_64" >/dev/null
echo no | avdmanager create avd -f --name pcs_test --package "system-images;android-36;google_apis;x86_64"
if [[ -e /dev/kvm && ! -w /dev/kvm ]]; then sudo setfacl -m "u:$(id -un):rw" /dev/kvm; fi
adb start-server
emulator -avd pcs_test -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -cores 2 -memory 2048 >out/emu.log 2>&1 &
trap 'adb emu kill || true; tail -20 out/emu.log' EXIT
timeout 180 bash -c 'until adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1; do sleep 3; done'
adb install out/PCS-Bridge.apk
adb shell am start -W -n org.pcs.ambridge/.Link
sleep 2
adb shell pidof org.pcs.ambridge
adb shell mkdir -p /data/local/tmp/fixture
adb push out/smoke/classes.dex /data/local/tmp/pcs.dex
adb shell chmod 444 /data/local/tmp/pcs.dex
adb shell dalvikvm -cp /data/local/tmp/pcs.dex org.pcs.ambridge.AndroidCheck /data/local/tmp/fixture

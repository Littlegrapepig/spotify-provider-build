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
export ANDROID_USER_HOME="$HOME/.android"
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | avdmanager create avd -f -n pcs_test -p "$ANDROID_AVD_HOME/pcs_test.avd" -k "system-images;android-36;google_apis;x86_64" --device pixel_6
if [[ ! -s "$ANDROID_AVD_HOME/pcs_test.ini" ]]; then
  test -s "$ANDROID_AVD_HOME/pcs_test.avd/config.ini"
  printf 'avd.ini.encoding=UTF-8\npath=%s\ntarget=android-36\n' "$ANDROID_AVD_HOME/pcs_test.avd" > "$ANDROID_AVD_HOME/pcs_test.ini"
fi
emulator -list-avds | grep -Fx pcs_test
if [[ -e /dev/kvm && ! -w /dev/kvm ]]; then sudo setfacl -m "u:$(id -un):rw" /dev/kvm; fi
adb start-server
emulator -avd pcs_test -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader -cores 2 -memory 2048 >out/emu.log 2>&1 &
emu_pid=$!
trap 'adb emu kill || true; tail -20 out/emu.log' EXIT
for i in {1..80}; do
  kill -0 "$emu_pid" || exit 1
  if adb shell getprop sys.boot_completed 2>/dev/null | grep -q 1; then break; fi
  sleep 3
done
adb shell getprop sys.boot_completed | grep -q 1
adb install out/PCS-Bridge.apk
adb shell am start -W -n org.pcs.ambridge/.Link
sleep 2
adb shell pidof org.pcs.ambridge
bt=$(dirname "$d8")
"$bt/aapt2" link -I "$android" --manifest am-pcs/android-check/AndroidManifest.xml -o out/check.apk
(cd out/smoke && zip -q ../check.apk classes.dex)
"$bt/zipalign" -f 4 out/check.apk out/check-aligned.apk
keytool -genkeypair -noprompt -keystore out/test-only.p12 -alias ci -keyalg RSA -keysize 2048 -validity 2 -storepass ephemeral -dname "CN=CI synthetic test"
"$bt/apksigner" sign --ks out/test-only.p12 --ks-pass pass:ephemeral --out out/android-check.apk out/check-aligned.apk
adb install -t out/android-check.apk
adb shell am instrument -w org.pcs.amcheck/.Runner | tee out/runtime-check.txt
grep -q PASS_SQLITE_CSV_JSONL_ZIP out/runtime-check.txt

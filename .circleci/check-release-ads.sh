#!/usr/bin/env bash
set -euo pipefail
[[ "${CIRCLE_BRANCH:-}" == main && -z "${CIRCLE_TAG:-}" ]]
test "$(git rev-parse HEAD)" = "$(git ls-remote --exit-code origin refs/heads/main | cut -f1)"
src="$PWD/.circleci"
work=$(mktemp -d)
cd "$work"
trap 'rm -rf -- "$work"' EXIT
umask 077
curl -fsSL --retry 2 --max-time 180 https://github.com/DATACUBEAU/Datacube_Au/releases/download/android-test-ab03af49e69d/DataCube-AU-Android-arm64.apk -o au.apk
echo 'ea97e30f41a5b9d3ee88dc52b4f9572b31c37c79d89a15e1d345255350f84af6  au.apk' | sha256sum -c -
sdk="${ANDROID_HOME:-$ANDROID_SDK_ROOT}"
bt=$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)
api=$(find "$sdk/platforms" -name android.jar | grep -E "/android-[0-9]+/android.jar$" | sort -V | tail -1)
"$bt/apksigner" verify --print-certs au.apk > cert
grep -i 'certificate SHA-256 digest: 63093969BB7853080E8B9A203231DBAE87D02103847A1D1E869CA71F7189CBC2' cert
cat >AndroidManifest.xml <<'XML'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="au.datacube.adcheck">
  <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35"/>
  <application android:allowBackup="false" android:testOnly="true"/>
  <instrumentation android:name=".Check" android:targetPackage="au.datacube.app"/>
</manifest>
XML
mkdir classes
javac -source 8 -target 8 -classpath "$api" -d classes "$src/Check.java"
"$bt/d8" --min-api 26 --lib "$api" --output . classes/au/datacube/adcheck/*.class
"$bt/aapt2" link -I "$api" --manifest AndroidManifest.xml -o check.apk
zip -q check.apk classes.dex
"$bt/zipalign" -f 4 check.apk aligned.apk
# Instrumentation requires matching signatures. Neither the runner nor the key is exported.
printf '%s' "$ANDROID_RELEASE_KEYSTORE_BASE64" | base64 --decode > signer.jks
"$bt/apksigner" sign --ks signer.jks --ks-key-alias "$ANDROID_RELEASE_KEY_ALIAS" \
    --ks-pass env:ANDROID_RELEASE_STORE_PASSWORD --key-pass env:ANDROID_RELEASE_KEY_PASSWORD \
    --out instrument.apk aligned.apk
rm -f signer.jks
unset ANDROID_RELEASE_KEYSTORE_BASE64 ANDROID_RELEASE_STORE_PASSWORD ANDROID_RELEASE_KEY_PASSWORD GITHUB_RELEASE_TOKEN
image='system-images;android-30;google_apis;x86_64'
if ! test -f "$sdk/system-images/android-30/google_apis/x86_64/system.img"; then
    sdkmanager "$image" > sdk.log || { tail sdk.log; exit 1; }
fi
echo no | avdmanager create avd -f -n aucheck -k "$image"
"$sdk/emulator/emulator" -avd aucheck -no-window -no-snapshot -no-audio -no-boot-anim -gpu swiftshader_indirect -memory 3072 -cores 2 > emulator.log 2>&1 &
trap 'adb emu kill >/dev/null 2>&1 || true; rm -rf -- "$work"' EXIT
timeout 180 bash -c 'adb wait-for-device; until adb shell getprop sys.boot_completed | grep -q 1; do sleep 3; done' || { tail -30 emulator.log; exit 1; }
adb shell getprop ro.product.cpu.abilist | tee abi.txt
grep -q arm64-v8a abi.txt
adb shell input keyevent 82
adb install -r au.apk
adb install -t instrument.apk
adb logcat -c
timeout 390 adb shell am instrument -w au.datacube.adcheck/.Check | tee result.txt
adb logcat -d -s AuAdCheck:I | tail -18
adb shell am force-stop au.datacube.app
adb uninstall au.datacube.adcheck
grep -F 'TEST_MODE_OFF' result.txt
grep -F 'INSTRUMENTATION_CODE: -1' result.txt
for slot in HOME DOCUMENT_OVERVIEW SETTINGS; do grep -F "$slot VISIBLE_HEADLINE" result.txt; done
grep -F 'loadReward LOADED' result.txt
grep -F 'loadWelcome LOADED' result.txt

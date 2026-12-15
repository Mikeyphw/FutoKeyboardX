#!/usr/bin/env bash
# Dedicated disposable hosted emulator, exact checked-out source; never run on Termux.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_OS:-}" == Linux && -z "${TERMUX_VERSION:-}" ]]
[[ "$(git rev-parse HEAD)" == "${EXPECTED_SHA:?}" ]]
root="${ANDROID_HOME:?}"
image='system-images;android-35;google_apis;x86_64'
sdkmanager="$root/cmdline-tools/latest/bin/sdkmanager"
[[ -x "$sdkmanager" && -c /dev/kvm ]]
# Hosted ephemeral runner only; KVM is needed for the emulator.
sudo chmod a+rw /dev/kvm
"$sdkmanager" --install 'platform-tools' 'emulator' "$image"
printf 'no\n' | "$root/cmdline-tools/latest/bin/avdmanager" create avd --name futox-collection --package "$image" --device pixel_6
adb="$root/platform-tools/adb"
export ANDROID_SERIAL=emulator-5554
"$root/emulator/emulator" -avd futox-collection -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect >"$RUNNER_TEMP/collection-emulator.log" 2>&1 &
emulator_pid=$!
trap '"$adb" emu kill >/dev/null 2>&1 || true; kill "$emulator_pid" 2>/dev/null || true' EXIT
timeout 300 "$adb" wait-for-device
for ((i=0;i<180;i++)); do
    if [[ $("$adb" shell getprop sys.boot_completed | tr -d '\r') == 1 ]]; then break; fi
    kill -0 "$emulator_pid"
    sleep 2
done
[[ $("$adb" shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
"$adb" shell input keyevent 82
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
    "$adb" shell settings put global "$setting" 0
done
"$adb" shell getprop ro.build.fingerprint >"$RUNNER_TEMP/collection-device.txt"
./gradlew --no-daemon :connectedUnstableDebugAndroidTest \
    -Pandroid.testInstrumentationRunnerArguments.class=org.futo.inputmethod.latin.uix.collections.CollectionReturnNavigationTest
python3 -B futox/sync/collection_instrumentation.py build/outputs/androidTest-results/connected
[[ "$(git rev-parse HEAD)" == "$EXPECTED_SHA" ]]
python3 -B futox/sync/build_inputs.py --output "$RUNNER_TEMP/collection-post-inputs.json"
cmp "$RUNNER_TEMP/collection-inputs.json" "$RUNNER_TEMP/collection-post-inputs.json"

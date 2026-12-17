#!/usr/bin/env bash
# Hosted-only test stages. ReactiveCircus owns AVD creation, boot and cleanup.
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_OS:-}" == Linux && -z "${TERMUX_VERSION:-}" ]]
[[ "$(git rev-parse HEAD)" == "${EXPECTED_SHA:?}" ]]
root="${ANDROID_HOME:?}"
evidence="${RUNNER_TEMP:?}/collection-evidence"
args=(--no-daemon --no-parallel --max-workers=2 --console=plain)
adb="$root/platform-tools/adb"
tools="$root/build-tools/35.0.0"

# Match lint_gate.py and hosted_stage.py: never rely on a local master branch,
# tags or the detached checkout's branch name. Recompute for every stage.
VERSION_CODE=$(git rev-list --first-parent --count HEAD)
[[ "$VERSION_CODE" =~ ^[1-9][0-9]*$ && "${#VERSION_CODE}" -le 10 ]]
(( VERSION_CODE <= 2100000000 ))
export VERSION_CODE
export VERSION_NAME='0.0.0-futox-ci'
export BRANCH_NAME='custom'

version_metadata() {
    printf 'source=%s\nVERSION_CODE=%s\nVERSION_NAME=%s\nBRANCH_NAME=%s\n' \
        "$EXPECTED_SHA" "$VERSION_CODE" "$VERSION_NAME" "$BRANCH_NAME"
}

verify_pair() {
    local app test apk package signer
    local -a apps tests
    shopt -s nullglob
    apps=(build/outputs/apk/unstable/debug/*.apk)
    tests=(build/outputs/apk/androidTest/unstable/debug/*.apk)
    [[ ${#apps[@]} == 1 && ${#tests[@]} == 1 ]]
    app="${apps[0]}"
    test="${tests[0]}"
    for apk in "$app" "$test"; do
        [[ -s "$apk" && ! -L "$apk" ]]
    done
    package=$("$tools/aapt" dump badging "$app" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    [[ "$package" == org.futo.inputmethod.latin.unstable ]]
    package=$("$tools/aapt" dump badging "$test" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")
    [[ "$package" == org.futo.inputmethod.latin.tests ]]
    for apk in "$app" "$test"; do
        signer=$("$tools/apksigner" verify --print-certs "$apk" | sed -n 's/^Signer #[0-9]* certificate SHA-256 digest: //p')
        [[ "$signer" =~ ^[0-9a-fA-F]{64}$ ]]
        printf '%s\n' "$signer"
    done
    sha256sum "$app" "$test"
}

profile_config() {
    local config
    config=$(python3 -B futox/sync/collection_profiles.py)
    mapfile -t values <<< "$config"
    [[ ${#values[@]} == 5 ]]
    api="${values[0]#api=}"
    size="${values[1]#size=}"
    density="${values[2]#density=}"
    font="${values[3]#font=}"
    rotation="${values[4]#rotation=}"
    [[ "$api" =~ ^(35|36)$ && "$size" =~ ^[0-9]+x[0-9]+$ && "$density" =~ ^[0-9]+$ &&
       "$font" =~ ^[0-9]+[.][0-9]+$ && "$rotation" =~ ^[01]$ ]]
}

case "${1:-}" in
    prepare)
        mkdir "$evidence"
        version_metadata >"$evidence/version-metadata.txt"
        cat "$evidence/version-metadata.txt"
        printf '%s\n' NOT_RUN >"$evidence/state.txt"
        [[ ! -e build/outputs/androidTest-results/connected ]]
        ./gradlew --no-daemon --version | tee "$evidence/gradle-version.txt"
        grep -Fx 'Gradle 8.14.3' "$evidence/gradle-version.txt"
        # Local task cache; no cross-source compiled output is restored.
        ./gradlew "${args[@]}" --build-cache :assembleUnstableDebug :assembleUnstableDebugAndroidTest 2>&1 | tee "$evidence/assemble.log"
        verify_pair >"$evidence/apk-pair.txt"
        [[ "$(sed -n '1p' "$evidence/apk-pair.txt")" == "$(sed -n '2p' "$evidence/apk-pair.txt")" ]]
        ;;
    preflight)
        version_metadata | cmp "$evidence/version-metadata.txt" -
        profile_config
        [[ -c /dev/kvm ]]
        if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then sudo chmod a+rw /dev/kvm; fi
        [[ -r /dev/kvm && -w /dev/kvm ]]
        sdkmanager="$root/cmdline-tools/latest/bin/sdkmanager"
        [[ -x "$sdkmanager" ]]
        for attempt in 1 2 3; do
            if "$sdkmanager" --install 'platform-tools' 'emulator' "system-images;android-$api;default;x86_64" 2>&1 | tee "$evidence/sdk-install-$attempt.log"; then
                break
            fi
            [[ "$attempt" != 3 ]] || exit 1
            sleep 10
        done
        image_properties="$root/system-images/android-$api/default/x86_64/source.properties"
        [[ -s "$image_properties" ]]
        grep -Fx "AndroidVersion.ApiLevel=$api" "$image_properties"
        grep -Fx 'SystemImage.TagId=default' "$image_properties"
        grep -Fx 'SystemImage.Abi=x86_64' "$image_properties"
        cp "$image_properties" "$evidence/system-image.properties"
        awk '/^MemAvailable:/ {found=1; if ($2 < 5*1024*1024) exit 1} END {if (!found) exit 1}' /proc/meminfo
        grep '^MemAvailable:' /proc/meminfo >"$evidence/memory.txt"
        "$root/emulator/emulator" -accel-check | tee "$evidence/acceleration.txt"
        avd_root="${ANDROID_AVD_HOME:-$HOME/.android/avd}"
        mkdir -p "$avd_root"
        df -Pk "$avd_root" | tee "$evidence/disk.txt"
        available=$(df -Pk "$avd_root" | awk 'END {print $4}')
        [[ "$available" =~ ^[0-9]+$ ]]
        (( available >= 4*1024*1024 ))
        ;;
    run)
        version_metadata | cmp "$evidence/version-metadata.txt" -
        profile_config
        attempt="${2:-1}"
        [[ "$attempt" == 1 || "$attempt" == 2 ]]
        if [[ "$attempt" == 1 ]]; then
            [[ "$(cat "$evidence/state.txt")" == NOT_RUN ]]
        else
            [[ "$(cat "$evidence/state.txt")" == INFRASTRUCTURE_BLOCKED ]]
        fi
        [[ ! -e "$evidence/test-started.txt" && ! -e "$evidence/direct-execution" && ! -e build/outputs/androidTest-results/connected ]]
        printf '%s\n' ADMISSION_PENDING >"$evidence/state.txt"
        attempt_dir="$evidence/attempt-$attempt"
        mkdir "$attempt_dir"
        export ANDROID_SERIAL=emulator-5554
        # Runner waits for boot; independently refuse the wrong or extra devices.
        [[ "$("$adb" devices | awk 'NR>1 && NF {print $1, $2}')" == 'emulator-5554 device' ]]
        [[ "$(timeout 15 "$adb" shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
        [[ "$(timeout 15 "$adb" shell getprop ro.build.version.sdk | tr -d '\r')" == "$api" ]]
        [[ "$(timeout 15 "$adb" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
        [[ "$(timeout 15 "$adb" shell getprop ro.product.cpu.abi | tr -d '\r')" == x86_64 ]]
        [[ "$(timeout 15 "$adb" shell id -u | tr -d '\r')" == 2000 ]]
        timeout 15 "$adb" shell pm path android >"$evidence/package-manager.txt"
        grep -q '^package:' "$evidence/package-manager.txt"
        timeout 15 "$adb" shell getprop ro.build.fingerprint >"$attempt_dir/device.txt"
        cp "$attempt_dir/device.txt" "$evidence/device.txt"
        capture_foreground() {
            local phase="$1"
            # Collect only device/power state and window identities on this synthetic runner.
            {
                timeout 15 "$adb" shell dumpsys power | grep -E 'mWakefulness=|mStayOn=|mIsPowered=' || true
                timeout 15 "$adb" shell dumpsys window | grep -E 'mCurrentFocus=|mFocusedApp=|mShowingLockscreen=|mKeyguardShowing=' || true
            } >"$attempt_dir/foreground-$phase.txt" 2>&1
        }
        trap 'capture_foreground after; timeout 30 "$adb" logcat -d -t 3000 >"$attempt_dir/logcat.txt" 2>&1 || true' EXIT
        [[ ! -e build/outputs/androidTest-results/connected ]]
        verify_pair >"$evidence/apk-pair-before.txt"
        cmp "$evidence/apk-pair.txt" "$evidence/apk-pair-before.txt"
        # Keep only this fresh hosted emulator awake. Never remove credentials or
        # disable keyguard; the scenarios deliberately exercise real screen-off.
        timeout 15 "$adb" shell svc power stayon true
        timeout 15 "$adb" shell settings put system screen_off_timeout 1800000
        [[ "$(timeout 15 "$adb" shell settings get system screen_off_timeout | tr -d '\r')" == 1800000 ]]
        stay_on=$(timeout 15 "$adb" shell settings get global stay_on_while_plugged_in | tr -d '\r')
        [[ "$stay_on" =~ ^[1-9][0-9]*$ ]]
        timeout 15 "$adb" shell input keyevent KEYCODE_WAKEUP
        timeout 15 "$adb" shell wm dismiss-keyguard
        timeout 15 "$adb" shell cmd statusbar collapse
        # StudyFlow's offline test environment; leave platform security intact.
        timeout 15 "$adb" shell wm size "$size"
        timeout 15 "$adb" shell wm density "$density"
        timeout 15 "$adb" shell wm user-rotation lock "$rotation"
        timeout 15 "$adb" shell wm size | tr -d '\r' | tee "$attempt_dir/display-size.txt"
        timeout 15 "$adb" shell wm density | tr -d '\r' | tee "$attempt_dir/display-density.txt"
        # wm omits the Override line when the requested value equals the physical default.
        # The last reported size/density is the effective value in either case.
        tail -n 1 "$attempt_dir/display-size.txt" | grep -Ex "(Physical|Override) size: $size"
        tail -n 1 "$attempt_dir/display-density.txt" | grep -Ex "(Physical|Override) density: $density"
        timeout 15 "$adb" shell settings put system font_scale "$font"
        [[ "$(timeout 15 "$adb" shell settings get system font_scale | tr -d '\r')" == "$font" ]]
        timeout 15 "$adb" shell svc wifi disable
        timeout 15 "$adb" shell svc data disable
        capture_foreground before
        # Real Settings activity foreground proof, not just boot_completed.
        if python3 -B futox/sync/emulator_admission.py admit "$attempt_dir/admission" "$attempt"; then
            python3 -B futox/sync/emulator_admission.py verify "$attempt_dir/admission" "$attempt"
        else
            rc=$?
            if [[ "$rc" != 42 ]]; then exit "$rc"; fi
            printf '%s\n' INFRASTRUCTURE_BLOCKED >"$evidence/state.txt"
            echo "Emulator admission blocked before any test execution (attempt $attempt)" >&2
            # Return control to the workflow only for the first admission failure;
            # required CI still demands actual execution and independent verification.
            if [[ "$attempt" == 1 ]]; then exit 0; fi
            exit 42
        fi
        printf '%s\n' "$attempt" >"$evidence/admitted-attempt.txt"
        for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
            "$adb" shell settings put global "$setting" 0
        done
        printf '%s\n' "$attempt" >"$evidence/test-started.txt"
        printf '%s\n' EXECUTION_STARTED >"$evidence/state.txt"
        python3 -B futox/sync/collection_isolated.py run "$evidence" "$attempt" 2>&1 | tee "$evidence/direct.log"
        verify_pair >"$evidence/apk-pair-after.txt"
        cmp "$evidence/apk-pair.txt" "$evidence/apk-pair-after.txt"
        printf '%s\n' EXECUTED >"$evidence/state.txt"
        ;;
    verify)
        version_metadata | cmp "$evidence/version-metadata.txt" -
        profile_config
        [[ "$(cat "$evidence/state.txt")" == EXECUTED ]]
        attempt=$(cat "$evidence/admitted-attempt.txt")
        [[ "$attempt" == 1 || "$attempt" == 2 ]]
        [[ "$(cat "$evidence/test-started.txt")" == "$attempt" ]]
        python3 -B futox/sync/emulator_admission.py verify "$evidence/attempt-$attempt/admission" "$attempt"
        cmp "$evidence/apk-pair.txt" "$evidence/apk-pair-before.txt"
        cmp "$evidence/apk-pair.txt" "$evidence/apk-pair-after.txt"
        verify_pair >"$evidence/apk-pair-verified.txt"
        cmp "$evidence/apk-pair.txt" "$evidence/apk-pair-verified.txt"
        python3 -B futox/sync/collection_isolated.py verify "$evidence" "$attempt" | tee "$evidence/roster.txt"
        [[ "$(git rev-parse HEAD)" == "$EXPECTED_SHA" ]]
        python3 -B futox/sync/build_inputs.py --output "$RUNNER_TEMP/collection-post-inputs.json"
        cmp "$RUNNER_TEMP/collection-inputs.json" "$RUNNER_TEMP/collection-post-inputs.json"
        if [[ "${FUTOX_CI_MODE:-full}" == recovery ]]; then
            printf '%s\n' PASS_RECOVERY_ONLY >"$evidence/state.txt"
        else
            [[ "${FUTOX_CI_MODE:-full}" == full ]]
            printf '%s\n' PASS_HOSTED_INSTRUMENTATION >"$evidence/state.txt"
        fi
        ;;
    *) echo 'Expected prepare, preflight, run or verify' >&2; exit 2 ;;
esac

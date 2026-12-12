#!/usr/bin/env bash
# Invoked only in a hosted GitHub Linux runner; no release signing or upload credentials.
if [[ "${GITHUB_ACTIONS:-}" != true || "${RUNNER_OS:-}" != Linux || -n "${TERMUX_VERSION:-}" ]]; then
    echo 'Hosted Linux Android runner required' >&2
    exit 2
fi
export ANDROID_HOME="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -x ./gradlew && -f "${RUNNER_TEMP:?}/build-inputs.json" && -n "${ANDROID_HOME:-}" ]] || exit 2
# The source currently pins AGP 8.10.1, Gradle 8.14.3, SDK 35 and NDK 28.2.
# Missing/changing toolchain requirements fail in Gradle rather than silently changing policy.
python3 -B futox/sync/android_sdk.py || exit 1
VERSION_CODE="$(git rev-list --first-parent --count HEAD)" || exit 1
short_head="$(git rev-parse --short=12 HEAD)" || exit 1
VERSION_NAME="0.0.0-futox-ci-$short_head"
export VERSION_CODE VERSION_NAME BRANCH_NAME=custom
# Finish the strict tests/lint gate before requesting expensive native assembly.
./gradlew --no-daemon --stacktrace testUnstableDebugUnitTest lintUnstableDebug || exit 1
./gradlew --no-daemon --stacktrace assembleUnstableDebug || exit 1
python3 -B futox/sync/build_inputs.py --output "$RUNNER_TEMP/post-build-inputs.json" || exit 1
python3 - <<'PY'
import hashlib, json, os, pathlib, subprocess
root = pathlib.Path.cwd()
tmp = pathlib.Path(os.environ['RUNNER_TEMP'])
inputs = tmp / 'build-inputs.json'
def digest(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()
apks = sorted(root.glob('build/outputs/apk/unstable/debug/*.apk'))
if not apks or not all(p.stat().st_size > 0 for p in apks):
    raise SystemExit("No APK produced")
head = subprocess.check_output(['git','rev-parse','HEAD'], text=True).strip()
before = json.loads(inputs.read_text())
after = json.loads((tmp / 'post-build-inputs.json').read_text())
if before != after or before['git_inputs'][0]['commit'] != head:
    raise SystemExit('Build source or tool identity drift')
gradle_home = pathlib.Path(os.environ['GRADLE_USER_HOME'])
modules = gradle_home / 'caches/modules-2/files-2.1'
if not modules.is_dir():
    raise SystemExit('Gradle resolved-artifact inventory missing')
resolved = {str(p.relative_to(modules)): digest(p) for p in sorted(modules.rglob('*')) if p.is_file()}
if not resolved:
    raise SystemExit('No resolved Gradle artifacts')
receipt = {'schema': 1, 'commit': head, 'inputs_sha256': digest(inputs),
           'apks': {p.name: digest(p) for p in apks}, 'gradle_resolved_artifacts': resolved,
           'runner_image_version': os.environ.get('ImageVersion'),
           'sdk_packages': {name: digest(pathlib.Path(os.environ['ANDROID_HOME']) / name / 'source.properties')
                            for name in ('platforms/android-35', 'build-tools/35.0.0', 'ndk/28.2.13676358')},
           'signing': 'upstream debug key; not a release', 'reuse_eligible': False}
(tmp / 'build-receipt.json').write_text(json.dumps(receipt, sort_keys=True, indent=2)+'\n')
print(json.dumps(receipt, sort_keys=True))
PY

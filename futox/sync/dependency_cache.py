"""Exact-input dependency download cache, not qualification or artifact reuse."""
import hashlib
import json
import os
import re
import sys
from pathlib import Path

from android_sdk import PACKAGES, missing_packages, sdk_root
from upstream import Refusal, digest, require


def key(temp, sdk, env):
    required = ('platforms/android-35/android.jar', 'build-tools/35.0.0/apksigner',
                'build-tools/35.0.0/aapt', 'ndk/28.2.13676358/toolchains/llvm/prebuilt/linux-x86_64/bin/clang')
    for item in required:
        path = sdk / item
        require(path.is_file() and path.resolve().is_relative_to(sdk)
                and (item.endswith('.jar') or os.access(path, os.X_OK)), f'SDK tool unavailable: {item}')
    require(not missing_packages(sdk), 'SDK identity incomplete')
    inputs = json.loads((temp / 'build-inputs.json').read_text())
    require(re.search(r'\bversion "21(?:[."])', inputs['java_version']) is not None, 'JDK 21 required')
    fields = {'inputs': inputs, 'runner_image': env.get('ImageVersion'),
              'packages': {name: digest(sdk / info[0] / 'source.properties')
                           for name, info in PACKAGES.items()},
              'protocol': 2}
    require(fields['runner_image'], 'Runner image identity missing')
    return hashlib.sha256(json.dumps(fields, sort_keys=True).encode()).hexdigest()


def inventory(home):
    root = home / 'caches/modules-2/files-2.1'
    require(root.is_dir() and not root.is_symlink(), 'Dependency inventory missing')
    records = {}
    for path in sorted(root.rglob('*')):
        require(not path.is_symlink(), 'Symlink in dependency cache')
        if path.is_dir():
            continue
        parts = path.relative_to(root).parts
        require(path.is_file() and len(parts) == 5 and re.fullmatch(r'[0-9a-f]{1,40}', parts[3]),
                f'Unexpected Gradle dependency cache layout: {path.name}')
        with path.open('rb') as stream:
            actual = hashlib.file_digest(stream, 'sha1').hexdigest()
        # Gradle 8.14.3 GroupedAndNamedUniqueFileStore.stripLeadingZeros
        # retains its historical unpadded SHA-1 directory representation.
        # Compare all 160 bits: a truncated prefix/suffix is not a match.
        require(parts[3] in (actual, actual.lstrip('0') or '0'),
                f'Gradle content address mismatch: {path.name}')
        records[path.relative_to(root).as_posix()] = digest(path)
        require(len(records) <= 100000, 'Dependency inventory too large')
    require(records, 'Empty dependency cache')
    return records


def metadata_inventory(home):
    root = home / 'caches/modules-2'
    directories = sorted(root.glob('metadata-2.*'))
    require(directories, 'Gradle resolution metadata missing')
    result = {}
    for directory in directories:
        require(directory.is_dir() and not directory.is_symlink(), 'Unsafe resolution metadata')
        for path in sorted(directory.rglob('*')):
            require(not path.is_symlink(), 'Symlink in resolution metadata')
            if path.is_dir():
                continue
            require(path.is_file(), 'Invalid resolution metadata file')
            if path.name.endswith('.lock') or path.name == 'gc.properties':
                continue
            result[path.relative_to(root).as_posix()] = digest(path)
    require(result and len(result) <= 100000, 'Invalid resolution metadata inventory')
    return result


def set_offline(value):
    with open(os.environ['GITHUB_ENV'], 'a', encoding='utf-8') as stream:
        stream.write(f'FUTOX_GRADLE_OFFLINE={value}\n')


def main(action):
    require(os.environ.get('GITHUB_ACTIONS') == 'true' and os.environ.get('RUNNER_OS') == 'Linux'
            and not os.environ.get('TERMUX_VERSION'), 'Hosted runner required')
    temp = Path(os.environ['RUNNER_TEMP']).resolve()
    home = Path(os.environ['GRADLE_USER_HOME']).resolve()
    require(home == temp / 'futox-gradle', 'Unexpected Gradle cache location')
    identity = key(temp, sdk_root(os.environ), os.environ)
    manifest = home / 'futox-dependencies.json'
    if action == 'key':
        with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as stream:
            stream.write(f'prefix=futox-downloads-v2-{identity}-ready-\n')
            stream.write(f'key=futox-downloads-v2-{identity}-ready-{os.environ["GITHUB_RUN_ID"]}-{os.environ["GITHUB_RUN_ATTEMPT"]}\n')
    elif action == 'verify':
        if not manifest.exists():
            require(not (home / 'caches/modules-2/files-2.1').exists()
                    and not list((home / 'caches/modules-2').glob('metadata-2.*')), 'Unbound restored dependencies')
            print('Cold dependency cache; online resolution required')
            set_offline(0)
            return
        require(not manifest.is_symlink(), 'Unsafe dependency manifest')
        saved = json.loads(manifest.read_text())
        require(saved == {'schema': 2, 'key': identity, 'files': inventory(home),
                          'metadata': metadata_inventory(home)},
                'Dependency cache identity or bytes differ')
        print('Exact-input dependency state verified; real offline Gradle tasks required')
        set_offline(1)
    elif action == 'snapshot':
        require((temp / 'build-receipt.json').is_file(), 'Complete hosted build receipt required')
        saved = {'schema': 2, 'key': identity, 'files': inventory(home),
                 'metadata': metadata_inventory(home)}
        manifest.write_text(json.dumps(saved, sort_keys=True, indent=2) + '\n')
        (temp / 'futox-dependency-receipt.json').write_text(manifest.read_text())
    else:
        raise ValueError('Unknown cache operation')


if __name__ == '__main__':
    try:
        main(sys.argv[1])
    except (Refusal, ValueError, OSError, KeyError) as error:
        raise SystemExit(f'DEPENDENCY CACHE REFUSED: {error}') from error

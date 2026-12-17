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
    with open(os.environ['GITHUB_OUTPUT'], 'a', encoding='utf-8') as stream:
        stream.write(f"state={'warm' if value else 'cold'}\n")


def verify_restoration(home, identity, matched_key, *, require_warm=False):
    manifest = home / 'futox-dependencies.json'
    prefix = f'futox-downloads-v2-{identity}-ready-'
    if not manifest.exists():
        require(not manifest.is_symlink() and not matched_key and not require_warm
                and not (home / 'caches/modules-2/files-2.1').exists()
                and not list((home / 'caches/modules-2').glob('metadata-2.*')), 'Missing or unbound restored dependencies')
        return False
    require(not manifest.is_symlink() and manifest.is_file(), 'Unsafe dependency manifest')
    require(re.fullmatch(re.escape(prefix) + r'[0-9]+-[0-9]+', matched_key) is not None,
            'Dependency cache match identity differs')
    saved = json.loads(manifest.read_text())
    require(saved == {'schema': 2, 'key': identity, 'files': inventory(home),
                      'metadata': metadata_inventory(home)}, 'Dependency cache identity or bytes differ')
    return True


def restoration_receipt(temp, home, identity, matched_key, restored, env):
    inputs = temp / 'build-inputs.json'
    git = json.loads(inputs.read_text())['git_inputs'][0]
    return {'schema': 1, 'state': 'warm' if restored else 'cold',
            'key': identity, 'matched_key': matched_key,
            'manifest_sha256': digest(home / 'futox-dependencies.json') if restored else None,
            'source': git['commit'], 'tree': git['tree'], 'inputs_sha256': digest(inputs),
            'run_id': env['GITHUB_RUN_ID'], 'attempt': env['GITHUB_RUN_ATTEMPT']}


def verify_offline_receipt(temp, identity, env):
    receipt = json.loads((temp / 'build-receipt.json').read_text())
    inputs = temp / 'build-inputs.json'
    git = json.loads(inputs.read_text())['git_inputs'][0]
    restore = json.loads((temp / 'futox-cache-restore.json').read_text())
    binding = {'source': git['commit'], 'tree': git['tree'],
               'run_id': env['GITHUB_RUN_ID'], 'attempt': env['GITHUB_RUN_ATTEMPT']}
    require(restore.get('schema') == 1 and restore.get('state') == 'warm'
            and restore.get('key') == identity and restore.get('inputs_sha256') == digest(inputs)
            and all(restore.get(k) == v for k, v in binding.items())
            and re.fullmatch(r'[0-9a-f]{64}', restore.get('manifest_sha256') or '') is not None
            and re.fullmatch(re.escape(f'futox-downloads-v2-{identity}-ready-') + r'[0-9]+-[0-9]+',
                             restore.get('matched_key') or '') is not None, 'Warm restoration receipt differs')
    restored_manifest = temp / 'futox-restored-dependencies.json'
    require(digest(restored_manifest) == restore['manifest_sha256'], 'Restored inventory digest differs')
    saved = json.loads(restored_manifest.read_text())
    require(saved.get('schema') == 2 and saved.get('key') == identity and saved.get('files')
            and saved.get('metadata') and saved['files'] == receipt.get('gradle_resolved_artifacts'),
            'Offline resolved dependency bytes differ from the restored inventory')
    require(receipt.get('gradle_offline') is True and receipt.get('inputs_sha256') == digest(inputs)
            and receipt.get('commit') == git['commit'],
            'Exact offline build receipt required')
    for field, path in (('lint_receipt_sha256', 'futox-lint/receipt.json'),
                        ('test_receipt_sha256', 'futox-stages/test.json'),
                        ('assembly_receipt_sha256', 'futox-stages/assemble.json')):
        file = temp / path
        stage = json.loads(file.read_text())
        require(receipt.get(field) == digest(file) and stage.get('offline') is True,
                f'Offline stage receipt differs: {path}')
        if field == 'lint_receipt_sha256':
            require(stage.get('status') == 'PASS_DIFFERENTIAL_LINT'
                    and stage.get('candidate') == binding['source'] and stage.get('candidate_tree') == binding['tree']
                    and stage.get('candidate_inputs_sha256') == digest(inputs)
                    and all(stage.get(k) == binding[k] for k in ('run_id', 'attempt')), 'Offline lint binding differs')
        else:
            require(all(stage.get(k) == v for k, v in binding.items())
                    and stage.get('state') == 'PASS', f'Offline stage binding differs: {path}')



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
    elif action in ('verify', 'require-warm'):
        restored = verify_restoration(home, identity, os.environ.get('FUTOX_CACHE_MATCH', ''),
                                      require_warm=action == 'require-warm')
        print('Exact-input dependency state verified; real offline Gradle tasks required' if restored
              else 'Cold dependency cache; online resolution required')
        record = restoration_receipt(temp, home, identity, os.environ.get('FUTOX_CACHE_MATCH', ''),
                                     restored, os.environ)
        if restored:
            (temp / 'futox-restored-dependencies.json').write_bytes(manifest.read_bytes())
        (temp / 'futox-cache-restore.json').write_text(json.dumps(record, sort_keys=True, indent=2) + '\n')
        set_offline(int(restored))
    elif action == 'verify-offline':
        require(os.environ.get('FUTOX_GRADLE_OFFLINE') == '1', 'Offline selection required')
        verify_offline_receipt(temp, identity, os.environ)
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

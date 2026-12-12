"""Real Git fixture regressions; no network, Android SDK or fake Gradle execution."""
import contextlib
import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / 'sync'))
import android_sdk as sdk
import build_inputs as inputs
import upstream as sync


@contextlib.contextmanager
def inside(path):
    before = Path.cwd()
    os.chdir(path)
    try:
        yield
    finally:
        os.chdir(before)


class SyncTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.repo = self.root / 'repo'
        self.repo.mkdir()
        self.ctx = inside(self.repo)
        self.ctx.__enter__()
        self.addCleanup(self.ctx.__exit__, None, None, None)
        sync.git('init', '-b', 'upstream')
        sync.git('config', 'user.name', 'Fixture')
        sync.git('config', 'user.email', 'fixture@example.invalid')
        Path('app.txt').write_text('upstream\n')
        self.mirror = self.commit('upstream root')
        sync.git('checkout', '-b', 'custom')
        Path('futox').mkdir()
        Path(sync.LOCK).write_text(self.mirror + '\n')
        Path('custom.txt').write_text('custom\n')
        self.base = self.commit('custom delta')
        sync.git('checkout', 'upstream')
        Path('app.txt').write_text('updated\n')
        self.latest = self.commit('upstream update')
        sync.git('checkout', 'custom')
        self.output = self.root / 'candidate'

    def commit(self, message):
        sync.git('add', '-A')
        sync.git('commit', '-m', message)
        return sync.sha('HEAD')

    def candidate(self):
        return sync.prepare(self.base, self.mirror, self.latest, self.output)

    def remote(self):
        remote = self.root / 'remote.git'
        sync.git('init', '--bare', str(remote))
        sync.git('push', str(remote), f'{self.base}:refs/heads/custom',
                 f'{self.mirror}:refs/heads/upstream-mirror')
        return remote

    def remote_refs(self, remote):
        return sync.out('ls-remote', str(remote), 'refs/heads/custom', 'refs/heads/upstream-mirror')

    def test_no_change_skips_candidate(self):
        self.assertIsNone(sync.prepare(self.base, self.mirror, self.mirror, self.output))
        self.assertFalse(self.output.exists())

    def test_replay_keeps_both_changes_and_source_checkout(self):
        receipt = self.candidate()
        result = sync.import_candidate(self.output, self.base, self.mirror, self.latest)
        self.assertEqual(receipt, result)
        self.assertEqual(sync.out('show', f'{result["candidate"]}:app.txt'), 'updated')
        self.assertEqual(sync.out('show', f'{result["candidate"]}:custom.txt'), 'custom')
        self.assertEqual(sync.lock(result['candidate']), self.latest)
        self.assertEqual(sync.sha('HEAD'), self.base)
        self.assertEqual(sync.out('status', '--porcelain'), '')

    def test_conflict_preserves_checkout_and_creates_no_candidate(self):
        Path('app.txt').write_text('custom edit\n')
        base = self.commit('conflicting edit')
        with self.assertRaisesRegex(sync.Refusal, 'conflict'):
            sync.prepare(base, self.mirror, self.latest, self.output)
        self.assertFalse(self.output.exists())
        self.assertEqual(sync.sha('HEAD'), base)
        self.assertEqual(sync.out('status', '--porcelain'), '')

    def test_upstream_rewrite_refused(self):
        sync.git('checkout', '--orphan', 'rewrite')
        Path('app.txt').write_text('unrelated')
        other = self.commit('unrelated')
        with self.assertRaisesRegex(sync.Refusal, 'history rewrite'):
            sync.prepare(self.base, self.mirror, other, self.output)

    def test_protected_license_and_infrastructure_refused(self):
        sync.git('checkout', 'upstream')
        Path('LICENSE.md').write_text('changed')
        latest = self.commit('license changes')
        with self.assertRaisesRegex(sync.Refusal, 'Protected upstream change'):
            sync.prepare(self.base, self.mirror, latest, self.output)

    def test_upstream_cannot_change_required_ci_policy(self):
        sync.git('checkout', 'upstream')
        Path('config').mkdir()
        Path('config/delivery-required-ci.json').write_text('{}')
        latest = self.commit('upstream policy change')
        with self.assertRaisesRegex(sync.Refusal, 'Protected upstream change'):
            sync.prepare(self.base, self.mirror, latest, self.output)

    def test_mirror_mismatch_refused(self):
        with self.assertRaisesRegex(sync.Refusal, 'Mirror does not match'):
            sync.prepare(self.base, self.latest, self.latest, self.output)

    def test_tampered_bundle_refused(self):
        self.candidate()
        with (self.output / 'candidate.bundle').open('ab') as stream:
            stream.write(b'corrupt')
        with self.assertRaisesRegex(sync.Refusal, 'digest mismatch'):
            sync.import_candidate(self.output, self.base, self.mirror, self.latest)

    def test_stale_candidate_refused(self):
        self.candidate()
        Path('another.txt').write_text('new custom')
        newbase = self.commit('concurrent custom')
        with self.assertRaisesRegex(sync.Refusal, 'stale'):
            sync.import_candidate(self.output, newbase, self.mirror, self.latest)

    def test_atomic_publish_success(self):
        remote = self.remote()
        self.candidate()
        receipt = sync.import_candidate(self.output, self.base, self.mirror, self.latest)
        sync.publish(receipt, remote=str(remote))
        self.assertEqual(self.remote_refs(remote).splitlines(), [
            receipt['candidate'] + '\trefs/heads/custom', self.latest + '\trefs/heads/upstream-mirror'])

    def test_atomic_push_refusal_preserves_both_refs(self):
        remote = self.remote()
        self.candidate()
        receipt = sync.import_candidate(self.output, self.base, self.mirror, self.latest)
        Path('another.txt').write_text('concurrent custom')
        newbase = self.commit('concurrent custom')
        sync.git('push', str(remote), f'{newbase}:refs/heads/custom')
        before = self.remote_refs(remote)
        with self.assertRaisesRegex(sync.Refusal, 'push failed'):
            sync.publish(receipt, remote=str(remote))
        self.assertEqual(self.remote_refs(remote), before)

    def test_receive_hook_rejection_preserves_both_refs(self):
        remote = self.remote()
        self.candidate()
        receipt = sync.import_candidate(self.output, self.base, self.mirror, self.latest)
        hook = remote / 'hooks/update'
        hook.write_text('#!/bin/sh\n[ "$1" != refs/heads/upstream-mirror ]\n')
        hook.chmod(0o755)
        before = self.remote_refs(remote)
        with self.assertRaisesRegex(sync.Refusal, 'push failed'):
            sync.publish(receipt, remote=str(remote))
        self.assertEqual(self.remote_refs(remote), before)

    def test_submodule_url_policy(self):
        for url in ('https://github.com/futo-org/layouts.git', 'https://gitlab.futo.org/keyboard/libs.git', 'https://huggingface.co/futo-org/model'):
            inputs.validate_url(url)
        for url in ('file:///tmp/a', 'http://github.com/a', 'https://evil.invalid/a', 'https://user@github.com/a', 'https://github.com:443/a', '../repo', 'https://github.com/a?secret=1'):
            with self.subTest(url=url), self.assertRaises(sync.Refusal):
                inputs.validate_url(url)

    def test_uninitialized_gitlink_refused(self):
        Path('.gitmodules').write_text('[submodule "sample"]\n\tpath = sample\n\turl = https://github.com/example/sample.git\n')
        sync.git('add', '.gitmodules')
        sync.git('update-index', '--add', '--cacheinfo', f'160000,{self.mirror},sample')
        sync.git('commit', '-m', 'submodule')
        self.assertEqual(inputs.modules(self.repo), [('sample', 'https://github.com/example/sample.git', self.mirror)])
        with self.assertRaisesRegex(sync.Refusal, 'Uninitialized submodule'):
            inputs.inventory(self.repo, False)

    def test_missing_gitlink_config_refused(self):
        sync.git('update-index', '--add', '--cacheinfo', f'160000,{self.mirror},sample')
        sync.git('commit', '-m', 'missing config')
        with self.assertRaisesRegex(sync.Refusal, 'Missing .gitmodules'):
            inputs.modules(self.repo)

    def test_recursive_gitlink_inventory_and_mismatch(self):
        def repository(path, url, body):
            path.mkdir()
            sync.git('init', '-b', 'main', cwd=path)
            sync.git('config', 'user.name', 'Fixture', cwd=path)
            sync.git('config', 'user.email', 'fixture@example.invalid', cwd=path)
            sync.git('remote', 'add', 'origin', url, cwd=path)
            (path / 'content.txt').write_text(body)
            sync.git('add', 'content.txt', cwd=path)
            sync.git('commit', '-m', 'initial', cwd=path)

        def link(parent, path, url):
            pin = sync.out('rev-parse', 'HEAD', cwd=parent / path)
            (parent / '.gitmodules').write_text(f'[submodule "{path}"]\n path = {path}\n url = {url}\n')
            sync.git('add', '.gitmodules', cwd=parent)
            sync.git('update-index', '--add', '--cacheinfo', f'160000,{pin},{path}', cwd=parent)
            sync.git('commit', '-m', 'nested submodule', cwd=parent)
            return pin

        first = 'https://github.com/example/first.git'
        second = 'https://gitlab.futo.org/example/second.git'
        repository(self.repo / 'first', first, 'first')
        repository(self.repo / 'first/second', second, 'second')
        nested_pin = link(self.repo / 'first', 'second', second)
        first_pin = link(self.repo, 'first', first)
        rows = inputs.inventory(self.repo, False)
        self.assertEqual([row['path'] for row in rows], ['.', 'first', 'first/second'])
        self.assertEqual([row['commit'] for row in rows[1:]], [first_pin, nested_pin])
        sync.git('remote', 'set-url', 'origin', 'https://github.com/example/wrong.git', cwd=self.repo / 'first/second')
        with self.assertRaisesRegex(sync.Refusal, 'origin mismatch'):
            inputs.inventory(self.repo, False)

    def test_second_sync_preserves_custom_delta(self):
        self.candidate()
        receipt = sync.import_candidate(self.output, self.base, self.mirror, self.latest)
        sync.git('checkout', '--detach', receipt['candidate'])
        sync.git('checkout', 'upstream')
        Path('app.txt').write_text('second update\n')
        later = self.commit('second upstream update')
        sync.git('checkout', '--detach', receipt['candidate'])
        second = sync.prepare(receipt['candidate'], self.latest, later, self.root / 'second')
        self.assertEqual(sync.out('show', f'{second["candidate"]}:custom.txt'), 'custom')
        self.assertEqual(sync.out('show', f'{second["candidate"]}:app.txt'), 'second update')
        self.assertEqual(sync.lock(second['candidate']), later)

    def test_hosted_only_build_refuses_local_execution(self):
        path = Path(__file__).resolve().parents[1] / 'sync/hosted-build.sh'
        result = subprocess.run(['bash', str(path)], env={'PATH': os.environ['PATH']}, capture_output=True, check=False)
        self.assertEqual(result.returncode, 2)
        self.assertIn(b'Hosted Linux', result.stderr)


class AndroidSdkTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name).resolve()

    def manager(self, version):
        path = self.root / 'cmdline-tools' / version / 'bin' / 'sdkmanager'
        path.parent.mkdir(parents=True)
        path.write_text('#!/bin/sh\nexit 0\n')
        path.chmod(0o755)
        return path

    def installed(self):
        for directory, key, value in sdk.PACKAGES.values():
            path = self.root / directory / 'source.properties'
            path.parent.mkdir(parents=True)
            path.write_text(f'{key}={value}\n')

    def test_latest_without_path(self):
        self.manager('12.0')
        latest = self.manager('latest')
        self.assertEqual(sdk.sdkmanager(self.root), latest)

    def test_versioned_fallback(self):
        self.manager('9.0')
        newer = self.manager('12.0')
        self.assertEqual(sdk.sdkmanager(self.root), newer)

    def test_missing_manager(self):
        with self.assertRaisesRegex(ValueError, 'No SDK manager'):
            sdk.sdkmanager(self.root)

    def test_symlink_escape(self):
        path = self.manager('latest')
        path.unlink()
        path.symlink_to('/bin/sh')
        with self.assertRaisesRegex(ValueError, 'Unsafe'):
            sdk.sdkmanager(self.root)

    def test_non_executable(self):
        path = self.manager('latest')
        path.chmod(0o644)
        with self.assertRaisesRegex(ValueError, 'non-executable'):
            sdk.sdkmanager(self.root)

    def test_installed_packages_skip_manager(self):
        self.installed()
        sdk.ensure(self.root)

    def test_install_exact_missing_packages_without_path_lookup(self):
        path = self.manager('latest')
        self.installed()
        metadata = self.root / 'ndk/28.2.13676358/source.properties'
        metadata.unlink()
        path.write_text('#!/bin/sh\n'
                        '[ "$1" = "--sdk_root=' + str(self.root) + '" ] || exit 4\n'
                        '[ "$2" = "--install" ] || exit 5\n'
                        '[ "$3" = "ndk;28.2.13676358" ] || exit 6\n'
                        '[ "$#" = 3 ] || exit 7\n'
                        'printf "Pkg.Revision=28.2.13676358\\n" > "' + str(metadata) + '"\n')
        sdk.ensure(self.root)
        self.assertEqual(sdk.missing_packages(self.root), [])

    def test_failed_install_preserves_failure(self):
        self.manager('latest').write_text('#!/bin/sh\nexit 7\n')
        with self.assertRaises(subprocess.CalledProcessError) as error:
            sdk.ensure(self.root)
        self.assertEqual(error.exception.returncode, 7)

    def test_false_success_refused(self):
        self.manager('latest')
        with self.assertRaisesRegex(ValueError, 'still missing'):
            sdk.ensure(self.root)

    def test_package_identity_mismatch(self):
        self.installed()
        (self.root / 'ndk/28.2.13676358/source.properties').write_text('Pkg.Revision=27\n')
        with self.assertRaisesRegex(ValueError, 'identity mismatch'):
            sdk.ensure(self.root)

    def test_conflicting_roots(self):
        other = self.root / 'other'
        other.mkdir()
        with self.assertRaisesRegex(ValueError, 'Conflicting'):
            sdk.sdk_root({'ANDROID_HOME': str(self.root), 'ANDROID_SDK_ROOT': str(other)})


class ComposeCompatibilityTests(unittest.TestCase):
    def test_compose_bom_alignment(self):
        root = Path(__file__).resolve().parents[2]
        pattern = r"androidx\.compose:compose-bom:([0-9.]+)"
        app = re.findall(pattern, (root / 'build.gradle').read_text())
        voice = re.findall(pattern, (root / 'voiceinput-shared/build.gradle').read_text())
        self.assertEqual(len(app), 1)
        self.assertEqual(voice, app, 'Compose and lint dependencies must remain aligned')

    def test_hosted_lint_remains_required(self):
        root = Path(__file__).resolve().parents[2]
        build = (root / 'futox/sync/hosted-build.sh').read_text()
        lint_gate = './gradlew --no-daemon --stacktrace testUnstableDebugUnitTest lintUnstableDebug || exit 1'
        assembly = './gradlew --no-daemon --stacktrace assembleUnstableDebug || exit 1'
        self.assertIn(lint_gate, build)
        self.assertIn(assembly, build)
        self.assertLess(build.index(lint_gate), build.index(assembly))
        self.assertNotIn('CoroutineCreationDuringComposition',
                         (root / 'voiceinput-shared/build.gradle').read_text())


    def test_both_hosted_routes_retain_failed_lint_reports(self):
        root = Path(__file__).resolve().parents[2]
        for workflow in ('futox-ci.yml', 'futox-upstream.yml'):
            with self.subTest(workflow=workflow):
                body = (root / '.github/workflows' / workflow).read_text()
                diagnostic = body.split('- name: Retain Android lint diagnostics', 1)[1]
                diagnostic = diagnostic.split('\n  publish:', 1)[0]
                self.assertIn('if: ${{ !cancelled() }}', diagnostic)
                self.assertIn('name: android-lint-diagnostics', diagnostic)
                self.assertIn('build/reports/lint-results-unstableDebug.xml', diagnostic)
                self.assertIn('lintReportUnstableDebug/lint-results-unstableDebug.txt', diagnostic)
                self.assertIn('voiceinput-shared/build/reports/lint-results-debug.xml', diagnostic)
                self.assertNotIn('qualified-debug-apks', diagnostic)
                self.assertNotIn('continue-on-error:', body)
                self.assertNotIn('build/outputs/apk/', diagnostic)
                self.assertIn('if-no-files-found: warn', diagnostic)

    def test_upstream_publish_still_requires_successful_build(self):
        root = Path(__file__).resolve().parents[2]
        body = (root / '.github/workflows/futox-upstream.yml').read_text()
        publish = body.split('\n  publish:', 1)[1]
        self.assertIn('needs: [prepare, build]', publish)
        self.assertIn("needs.build.result == 'success'", publish)


if __name__ == '__main__':
    unittest.main()

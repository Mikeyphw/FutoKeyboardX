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
import hashlib
import json
import xml.etree.ElementTree as ET

import android_sdk as sdk
import build_inputs as inputs
import dependency_cache as cache
import hosted_stage as stage
import lint_gate as lint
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
        self.assertEqual(len(app), 2)
        self.assertEqual(app, voice * 2, 'App, instrumentation and voice Compose BOMs must remain aligned')

    def test_hosted_lint_remains_required(self):
        root = Path(__file__).resolve().parents[2]
        build = (root / 'futox/sync/hosted-build.sh').read_text()
        gate = (root / 'futox/sync/lint_gate.py').read_text()
        self.assertIn("TASK = ':lintUnstableDebug'", gate)
        self.assertIn('strict_result(code', gate)
        self.assertIn('futox/sync/hosted_stage.py assemble || exit 1', build)
        self.assertIn('lint = verify_receipt(root, temp)', (root / 'futox/sync/hosted_stage.py').read_text())
        self.assertNotIn('CoroutineCreationDuringComposition',
                         (root / 'voiceinput-shared/build.gradle').read_text())
        for name in ('futox-qualification.yml', 'futox-upstream.yml'):
            workflow = (root / '.github/workflows' / name).read_text()
            self.assertLess(workflow.index('futox/sync/lint_gate.py'),
                            workflow.index('futox/sync/hosted-build.sh'))
            self.assertNotIn('continue-on-error:', workflow)

    def test_both_hosted_routes_retain_failed_lint_reports(self):
        root = Path(__file__).resolve().parents[2]
        for workflow in ('futox-qualification.yml', 'futox-upstream.yml'):
            with self.subTest(workflow=workflow):
                body = (root / '.github/workflows' / workflow).read_text()
                diagnostic = body.split('- name: Retain Android lint diagnostics', 1)[1]
                diagnostic = diagnostic.split('\n  warm:', 1)[0].split('\n  publish:', 1)[0].split('\n  required:', 1)[0]
                self.assertIn('if: ${{ !cancelled() }}', diagnostic)
                self.assertIn('name: android-lint-diagnostics', diagnostic)
                self.assertIn('build/reports/lint-results-unstableDebug.xml', diagnostic)
                self.assertIn('lintReportUnstableDebug/lint-results-unstableDebug.txt', diagnostic)
                self.assertIn('voiceinput-shared/build/reports/lint-results-debug.xml', diagnostic)
                self.assertNotIn('qualified-debug-apks', diagnostic)
                self.assertNotIn('continue-on-error:', body)
                self.assertNotIn('build/outputs/apk/', diagnostic)
                self.assertIn('if-no-files-found: warn', diagnostic)
                self.assertIn('runner.temp }}/build-receipt.json', diagnostic)
                self.assertIn('runner.temp }}/post-build-inputs.json', diagnostic)

    def test_warm_qualification_required_in_both_routes(self):
        root = Path(__file__).resolve().parents[2]
        for filename, producer in (('futox-qualification.yml', 'android'), ('futox-upstream.yml', 'build')):
            with self.subTest(filename=filename):
                body = (root / '.github/workflows' / filename).read_text()
                primary, warm = body.split('\n  warm:', 1)
                warm, gate = warm.split('\n  collection-build:', 1)
                self.assertIn("steps.cache_verification.outputs.state == 'warm'", primary)
                self.assertIn(f'needs.{producer}.outputs.cache_key', warm)
                self.assertIn('fail-on-cache-miss: true', warm)
                self.assertNotIn('restore-keys:', warm)
                self.assertIn('dependency_cache.py require-warm', warm)
                self.assertIn('dependency_cache.py verify-offline', warm)
                self.assertLess(warm.index('dependency_cache.py require-warm'), warm.index('lint_gate.py'))
                self.assertLess(warm.index('dependency_cache.py verify-offline'), warm.index('name: qualified-debug-apks'))
                self.assertIn('warm', gate)
                self.assertIn('cold', gate)
                self.assertIn('skipped', gate)
                self.assertIn('success', gate)

    def test_upstream_publish_still_requires_successful_build(self):
        root = Path(__file__).resolve().parents[2]
        body = (root / '.github/workflows/futox-upstream.yml').read_text()
        publish = body.split('\n  publish:', 1)[1]
        self.assertIn('needs: [prepare, build, warm, collection-build, collection-instrumentation, collection-evidence, collection-compatibility]', publish)
        self.assertIn("needs.collection-instrumentation.result == 'success'", publish)
        self.assertIn("needs.collection-evidence.result == 'success'", publish)
        self.assertIn("needs.build.result == 'success'", publish)


class DifferentialLintTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def report(self, name, rows, engine='lint 8.10.1'):
        path = self.root / name
        r = ET.Element('issues', {'format': '6', 'by': engine})
        for rule, severity, msg in rows:
            issue = ET.SubElement(r, 'issue', id=rule, severity=severity, message=msg)
            ET.SubElement(issue, 'location', file=str(self.root / 'res/values/strings.xml'))
        ET.ElementTree(r).write(path, encoding='utf-8')
        return lint.read_report(path, self.root)

    def test_inherited_translation_allowed(self):
        a = self.report('a.xml', [('MissingTranslation', 'Error', 'same')])
        b = self.report('b.xml', [('MissingTranslation', 'Error', 'same')])
        self.assertEqual(lint.compare(a, b), [])

    def test_new_translation_rejected(self):
        a = self.report('a.xml', [])
        b = self.report('b.xml', [('ExtraTranslation', 'Fatal', 'new')])
        self.assertTrue(lint.compare(a, b))

    def test_same_nontranslation_error_rejected(self):
        a = self.report('a.xml', [('NewApi', 'Error', 'same')])
        self.assertTrue(lint.compare(a, a))

    def test_duplicate_and_severity_promotion_rejected(self):
        a = self.report('a.xml', [('MissingTranslation', 'Error', 'same')])
        b = self.report('b.xml', [('MissingTranslation', 'Error', 'same')] * 2)
        self.assertTrue(lint.compare(a, b))
        c = self.report('c.xml', [('MissingTranslation', 'Fatal', 'same')])
        self.assertTrue(lint.compare(a, c))

    def test_warning_regression_rejected(self):
        a = self.report('a.xml', [])
        b = self.report('b.xml', [('UnusedResources', 'Warning', 'new')])
        self.assertTrue(lint.compare(a, b))

    def test_locale_order_and_improvement(self):
        a = self.report('a.xml', [('MissingTranslation', 'Error', '"x" is not translated in "de" (German), "en" (English)')])
        b = self.report('b.xml', [('MissingTranslation', 'Error', '"x" is not translated in "en" (English), "de" (German)')])
        c = self.report('c.xml', [('MissingTranslation', 'Error', '"x" is not translated in "de" (German)')])
        d = self.report('d.xml', [('MissingTranslation', 'Error', '"x" is not translated in "fr" (French)')])
        self.assertEqual(lint.compare(a, b), [])
        self.assertEqual(lint.compare(a, c), [])
        self.assertTrue(lint.compare(a, d))
        self.assertEqual(a['blocking'], 1)

    def test_engine_mismatch_refused(self):
        a = self.report('a.xml', [])
        b = self.report('b.xml', [], 'lint 9')
        with self.assertRaisesRegex(sync.Refusal, 'engine mismatch'):
            lint.compare(a, b)

    def test_malformed_xml_and_unlocated_issue_refused(self):
        p = self.root / 'bad.xml'
        p.write_text('<!DOCTYPE issues><issues format="6" by="lint"/>')
        with self.assertRaisesRegex(sync.Refusal, 'Unsafe lint XML'):
            lint.read_report(p, self.root)
        p.write_text('<issues format="6" by="lint"><issue id="NewApi" severity="Error" message="bad"/></issues>')
        with self.assertRaisesRegex(sync.Refusal, 'Unlocated'):
            lint.read_report(p, self.root)
        p.write_text('<issues format="6" by="lint"><issue id="NewApi" severity="Error" message="bad"><location file="/other/x"/></issue></issues>')
        with self.assertRaisesRegex(sync.Refusal, 'Foreign'):
            lint.read_report(p, self.root)

    def test_lint_engine_error_refused(self):
        with self.assertRaisesRegex(sync.Refusal, 'incomplete'):
            self.report('bad.xml', [('LintError', 'Error', 'crash')])

    def test_strict_exit_classification(self):
        report = self.report('a.xml', [('MissingTranslation', 'Error', 'same')])
        good = ("> Task :lintUnstableDebug FAILED\nLint found 1 errors, 0 warnings and 0 hints.\n"
                "Execution failed for task ':lintUnstableDebug'.\n"
                "Lint found errors in the project; aborting build.\nBUILD FAILED")
        lint.strict_result(1, good, report)
        for code, log in [(0, 'BUILD SUCCESSFUL'), (2, good), (1, good.replace('1 errors', '2 errors')),
                          (1, good + '\n> Task :compile FAILED'),
                          (1, good + '\nUnexpected failure during lint analysis')]:
            with self.subTest(code=code, log=log), self.assertRaises(sync.Refusal):
                lint.strict_result(code, log, report)
        lint.strict_result(0, 'BUILD SUCCESSFUL', self.report('empty.xml', []))

    def test_normalization_is_only_exact_bom(self):
        raw = b'prefix\n' + lint.OLD + b'\nsuffix\n'
        self.assertEqual(lint.normalize_voice(raw), raw.replace(lint.OLD, lint.NEW))
        self.assertEqual(lint.normalize_voice(raw.replace(lint.OLD, lint.NEW)), raw.replace(lint.OLD, lint.NEW))
        with self.assertRaises(sync.Refusal):
            lint.normalize_voice(b'unknown BOM')

    def test_hf19_only_reviewed_test_dependencies_normalized(self):
        candidate = (Path(__file__).resolve().parents[2] / lint.APP_BUILD).read_bytes()
        upstream = candidate.replace(lint.NEW_TEST_DEPS, lint.OLD_TEST_DEPS)
        self.assertEqual(candidate.count(lint.NEW_TEST_DEPS), 1)
        self.assertEqual(lint.normalize_app_tests(upstream), candidate)
        for altered in (candidate, upstream + b'\n',
                        upstream.replace(b'minSdk 24', b'minSdk 23'),
                        upstream.replace(lint.OLD_TEST_DEPS, b'')):
            with self.subTest(altered=altered), self.assertRaises(sync.Refusal):
                lint.normalize_app_tests(altered)

    def test_maven_mirror_exact_reviewed_normalization(self):
        settings = (Path(__file__).resolve().parents[2] / lint.SETTINGS).read_bytes()
        upstream = settings.replace(lint.CENTRAL_MIRROR, lint.CENTRAL_DECLARATION)
        self.assertEqual(settings.count(lint.CENTRAL_MIRROR), 2)
        self.assertNotIn(lint.CENTRAL_DECLARATION, settings)
        self.assertEqual(lint.normalize_settings(upstream), settings)
        self.assertEqual(settings.count(b'google()'), 2)
        self.assertEqual(settings.count(b'gradlePluginPortal()'), 1)
        self.assertIn(b'RepositoriesMode.FAIL_ON_PROJECT_REPOS', settings)

    def test_maven_mirror_refuses_unreviewed_settings(self):
        settings = (Path(__file__).resolve().parents[2] / lint.SETTINGS).read_bytes()
        upstream = settings.replace(lint.CENTRAL_MIRROR, lint.CENTRAL_DECLARATION)
        for altered in (settings, upstream + b'\n', upstream.replace(b'google()', b'mavenLocal()'),
                        upstream.replace(lint.CENTRAL_DECLARATION, b'', 1)):
            with self.subTest(altered=altered), self.assertRaises(sync.Refusal):
                lint.normalize_settings(altered)

    def test_real_baseline_checkout_keeps_original_tree(self):
        repo = self.root / 'repo'
        repo.mkdir()
        sync.git('init', '-b', 'main', cwd=repo)
        sync.git('config', 'user.name', 'Fixture', cwd=repo)
        sync.git('config', 'user.email', 'fixture@example.invalid', cwd=repo)
        voice = repo / lint.MODULE
        voice.parent.mkdir()
        voice.write_bytes(lint.OLD + b'\n')
        wrapper = repo / lint.WRAPPER
        wrapper.parent.mkdir(parents=True)
        wrapper.write_bytes(b'distributionUrl=https://services.gradle.org/distributions/gradle-8.14.3-bin.zip\n')
        application = repo / lint.APP_BUILD
        original_application = (Path(__file__).resolve().parents[2] / lint.APP_BUILD).read_bytes().replace(
            lint.NEW_TEST_DEPS, lint.OLD_TEST_DEPS)
        application.write_bytes(original_application)
        settings = repo / lint.SETTINGS
        original_settings = (Path(__file__).resolve().parents[2] / lint.SETTINGS).read_bytes().replace(
            lint.CENTRAL_MIRROR, lint.CENTRAL_DECLARATION)
        settings.write_bytes(original_settings)
        sync.git('add', '.', cwd=repo)
        sync.git('commit', '-m', 'base', cwd=repo)
        before = sync.out('rev-parse', 'HEAD', cwd=repo)
        staged = self.root / 'baseline'
        lint.stage_baseline(repo, staged, before)
        self.assertEqual(voice.read_bytes(), lint.OLD + b'\n')
        self.assertEqual((staged / lint.MODULE).read_bytes(), lint.NEW + b'\n')
        self.assertEqual((staged / lint.WRAPPER).read_bytes(), wrapper.read_bytes() + lint.WRAPPER_PIN)
        self.assertEqual(application.read_bytes(), original_application)
        self.assertEqual((staged / lint.APP_BUILD).read_bytes(), lint.normalize_app_tests(original_application))
        self.assertEqual(settings.read_bytes(), original_settings)
        self.assertEqual((staged / lint.SETTINGS).read_bytes(), lint.normalize_settings(original_settings))
        self.assertEqual(sync.out('rev-parse', 'HEAD', cwd=repo), before)


class DependencyCacheTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.home = Path(self.temp.name)
        data = b'fixture bytes'
        address = hashlib.sha1(data).hexdigest()
        self.path = self.home / 'caches/modules-2/files-2.1/example/artifact/1' / address / 'artifact.jar'
        self.path.parent.mkdir(parents=True)
        self.path.write_bytes(data)

    def test_verified_inventory(self):
        self.assertEqual(list(cache.inventory(self.home).values()), [hashlib.sha256(b'fixture bytes').hexdigest()])

    def test_gradle_unpadded_content_addresses(self):
        # Generate real content with one, two and three leading SHA-1 zeroes.
        # The hosted 1.4.0 POM had two; exercise both representations.
        for zeroes in (1, 2, 3):
            data = next(
                candidate for i in range(100000)
                if (candidate := f'<pom>{i}</pom>'.encode())
                and hashlib.sha1(candidate).hexdigest().startswith('0' * zeroes)
                and not hashlib.sha1(candidate).hexdigest().startswith('0' * (zeroes + 1))
            )
            full = hashlib.sha1(data).hexdigest()
            for address in (full, full.lstrip('0')):
                with self.subTest(address=address):
                    path = self.path.parents[1] / address / f'example-{zeroes}.pom'
                    path.parent.mkdir(exist_ok=True)
                    path.write_bytes(data)
                    relative = path.relative_to(self.home / 'caches/modules-2/files-2.1').as_posix()
                    self.assertEqual(cache.inventory(self.home)[relative], hashlib.sha256(data).hexdigest())
                    path.unlink()

    def test_short_hash_does_not_admit_wrong_bytes_or_partial_padding(self):
        data = next(f'pom-{i}'.encode() for i in range(100000)
                    if hashlib.sha1(f'pom-{i}'.encode()).hexdigest().startswith('00'))
        full = hashlib.sha1(data).hexdigest()
        for address, content in ((full.lstrip('0'), b'tampered'), (full[1:], data),
                                 (full.lstrip('0')[1:], data), (full[:-1], data),
                                 ('1', data), ('g' * 40, data), ('0' + full, data),
                                 (full.upper(), data)):
            with self.subTest(address=address):
                path = self.path.parents[1] / address / 'wrong.pom'
                path.parent.mkdir(exist_ok=True)
                path.write_bytes(content)
                with self.assertRaises(sync.Refusal):
                    cache.inventory(self.home)
                path.unlink()

    def test_exact_cache_restore_and_miss(self):
        identity = 'a' * 64
        matched = f'futox-downloads-v2-{identity}-ready-123-1'
        with tempfile.TemporaryDirectory() as tmp:
            empty = Path(tmp)
            self.assertFalse(cache.verify_restoration(empty, identity, ''))
            with self.assertRaises(sync.Refusal):
                cache.verify_restoration(empty, identity, '', require_warm=True)
            with self.assertRaises(sync.Refusal):
                cache.verify_restoration(empty, identity, matched)
        metadata = self.home / 'caches/modules-2/metadata-2.107'
        metadata.mkdir()
        (metadata / 'module.bin').write_bytes(b'metadata')
        manifest = self.home / 'futox-dependencies.json'
        manifest.write_text(json.dumps({'schema': 2, 'key': identity,
                                        'files': cache.inventory(self.home),
                                        'metadata': cache.metadata_inventory(self.home)}))
        self.assertTrue(cache.verify_restoration(self.home, identity, matched, require_warm=True))
        for bad in ('', matched + '-extra', matched.replace(identity, 'b' * 64)):
            with self.assertRaises(sync.Refusal):
                cache.verify_restoration(self.home, identity, bad, require_warm=True)
        (metadata / 'module.bin').write_bytes(b'changed')
        with self.assertRaises(sync.Refusal):
            cache.verify_restoration(self.home, identity, matched, require_warm=True)

    def test_offline_receipt_requires_all_stages(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            source, tree, identity = 'a' * 40, 'b' * 40, 'c' * 64
            env = {'GITHUB_RUN_ID': '123', 'GITHUB_RUN_ATTEMPT': '2'}
            binding = {'source': source, 'tree': tree, 'run_id': '123', 'attempt': '2'}
            inputs = root / 'build-inputs.json'
            inputs.write_text(json.dumps({'git_inputs': [{'commit': source, 'tree': tree}]}))
            restored_manifest = root / 'futox-restored-dependencies.json'
            artifacts = {'one': 'd' * 64}
            original = json.dumps({'schema': 2, 'key': identity, 'files': artifacts, 'metadata': {'meta': 'e' * 64}})
            restored_manifest.write_text(original)
            restore = {'schema': 1, 'state': 'warm', 'key': identity,
                       'matched_key': f'futox-downloads-v2-{identity}-ready-123-1',
                       'manifest_sha256': sync.digest(restored_manifest), 'inputs_sha256': sync.digest(inputs), **binding}
            restore_path = root / 'futox-cache-restore.json'
            restore_path.write_text(json.dumps(restore))
            receipt = {'gradle_offline': True, 'commit': source, 'inputs_sha256': sync.digest(inputs),
                       'gradle_resolved_artifacts': artifacts}
            for field, name in (('lint_receipt_sha256', 'futox-lint/receipt.json'),
                                ('test_receipt_sha256', 'futox-stages/test.json'),
                                ('assembly_receipt_sha256', 'futox-stages/assemble.json')):
                path = root / name
                path.parent.mkdir(exist_ok=True)
                stage = {'offline': True, 'state': 'PASS', **binding}
                if field == 'lint_receipt_sha256':
                    stage.update(status='PASS_DIFFERENTIAL_LINT', candidate=source,
                                 candidate_tree=tree, candidate_inputs_sha256=sync.digest(inputs))
                path.write_text(json.dumps(stage))
                receipt[field] = sync.digest(path)
            target = root / 'build-receipt.json'
            target.write_text(json.dumps(receipt))
            cache.verify_offline_receipt(root, identity, env)
            for key, wrong in (('state', 'cold'), ('attempt', '1'), ('tree', 'f' * 40),
                               ('manifest_sha256', ''), ('matched_key', 'other')):
                restore_path.write_text(json.dumps({**restore, key: wrong}))
                with self.assertRaises(sync.Refusal):
                    cache.verify_offline_receipt(root, identity, env)
            restore_path.write_text(json.dumps(restore))
            restored_manifest.write_text(original + '\n')
            with self.assertRaises(sync.Refusal):
                cache.verify_offline_receipt(root, identity, env)
            restored_manifest.write_text(original)
            receipt['gradle_resolved_artifacts'] = {'wrong': 'a' * 64}
            target.write_text(json.dumps(receipt))
            with self.assertRaises(sync.Refusal):
                cache.verify_offline_receipt(root, identity, env)
            receipt['gradle_resolved_artifacts'] = artifacts
            receipt['gradle_offline'] = False
            target.write_text(json.dumps(receipt))
            with self.assertRaises(sync.Refusal):
                cache.verify_offline_receipt(root, identity, env)
            receipt['gradle_offline'] = True
            path = root / 'futox-stages/test.json'
            for invalid in ({'offline': False}, {'attempt': '1'}, {'state': 'NOT_APPLICABLE_NO_SOURCE'}):
                path.write_text(json.dumps({'offline': True, 'state': 'PASS', **binding, **invalid}))
                receipt['test_receipt_sha256'] = sync.digest(path)
                target.write_text(json.dumps(receipt))
                with self.assertRaises(sync.Refusal):
                    cache.verify_offline_receipt(root, identity, env)

    def test_mutated_bytes_refused(self):
        self.path.write_bytes(b'changed')
        with self.assertRaisesRegex(sync.Refusal, 'content address mismatch'):
            cache.inventory(self.home)

    def test_symlink_refused(self):
        self.path.unlink()
        self.path.symlink_to('/etc/hosts')
        with self.assertRaisesRegex(sync.Refusal, 'Symlink'):
            cache.inventory(self.home)

    def test_missing_cache_refused(self):
        with self.assertRaisesRegex(sync.Refusal, 'missing'):
            cache.inventory(self.home / 'absent')


class HostedStageTests(unittest.TestCase):
    def test_no_source_not_claimed_as_test_pass(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            log = '> Task :testUnstableDebugUnitTest NO-SOURCE\nBUILD SUCCESSFUL'
            self.assertEqual(stage.test_inventory(root, log)['state'], 'NOT_APPLICABLE_NO_SOURCE')
            src = root / 'src/test/kotlin/Example.kt'
            src.parent.mkdir(parents=True)
            src.write_text('class Example')
            with self.assertRaisesRegex(sync.Refusal, 'contradicts'):
                stage.test_inventory(root, log)

    def test_actual_junit_roster_and_failures(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            log = '> Task :testUnstableDebugUnitTest\nBUILD SUCCESSFUL'
            with self.assertRaisesRegex(sync.Refusal, 'No actual'):
                stage.test_inventory(root, log)
            report = root / 'build/test-results/testUnstableDebugUnitTest/TEST-Example.xml'
            report.parent.mkdir(parents=True)
            report.write_text('<testsuite tests="1" skipped="0" failures="0" errors="0"><testcase name="x"/></testsuite>')
            self.assertEqual(stage.test_inventory(root, log)['tests'], 1)
            report.write_text('<testsuite tests="1" skipped="1" failures="0" errors="0"><testcase name="x"><skipped/></testcase></testsuite>')
            with self.assertRaisesRegex(sync.Refusal, 'No executed'):
                stage.test_inventory(root, log)


class HostedControlTests(unittest.TestCase):
    def test_offline_command_and_original_exit_using_explicit_stub(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            gradle = root / 'gradlew'
            gradle.write_text('#!/bin/sh\nprintf "%s\\n" "$*"\nexit 7\n')
            gradle.chmod(0o755)
            log = root / 'fixture.log'
            code = lint.run_gradle(root, log, dict(os.environ, FUTOX_GRADLE_OFFLINE='1'),
                                   [':lintUnstableDebug'], timeout=10)
            self.assertEqual(code, 7)
            self.assertIn('--offline', log.read_text())
            self.assertIn(':lintUnstableDebug', log.read_text())
            with self.assertRaisesRegex(sync.Refusal, 'Invalid offline selection'):
                lint.run_gradle(root, root / 'bad.log', dict(os.environ, FUTOX_GRADLE_OFFLINE='yes'),
                                [':lintUnstableDebug'])

    def test_metadata_inventory_mutation_and_lock_exclusion(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            metadata = root / 'caches/modules-2/metadata-2.107'
            metadata.mkdir(parents=True)
            data = metadata / 'module-metadata.bin'
            data.write_bytes(b'actual fixture metadata')
            (metadata / 'metadata.lock').write_text('transient lock')
            before = cache.metadata_inventory(root)
            self.assertEqual(len(before), 1)
            data.write_bytes(b'changed')
            self.assertNotEqual(cache.metadata_inventory(root), before)
            data.unlink()
            data.symlink_to('/etc/hosts')
            with self.assertRaisesRegex(sync.Refusal, 'Symlink'):
                cache.metadata_inventory(root)

    def test_wrapper_checksum_normalization_refuses_unknown_version(self):
        raw = b'distributionUrl=https://services.gradle.org/distributions/gradle-8.14.3-bin.zip\n'
        self.assertEqual(lint.normalize_wrapper(raw), raw + lint.WRAPPER_PIN)
        with self.assertRaises(sync.Refusal):
            lint.normalize_wrapper(raw.replace(b'8.14.3', b'9.0'))
        with self.assertRaises(sync.Refusal):
            lint.normalize_wrapper(raw + lint.WRAPPER_PIN)


if __name__ == '__main__':
    unittest.main()

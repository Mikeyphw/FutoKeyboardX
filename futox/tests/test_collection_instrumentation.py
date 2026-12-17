import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from xml.etree.ElementTree import Element, SubElement, ElementTree

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'futox/sync'))
from collection_instrumentation import CLASS, EXPECTED, verify


class CollectionInstrumentationTests(unittest.TestCase):
    def report(self, directory, names, outcome=None):
        suite = Element('testsuite')
        for name in names:
            node = SubElement(suite, 'testcase', classname=CLASS, name=name)
            if outcome:
                SubElement(node, outcome)
        ElementTree(suite).write(directory / 'results.xml')

    def test_exact_roster(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            self.report(path, EXPECTED)
            self.assertEqual(verify(path), EXPECTED)

    def test_missing_duplicate_failed_and_skipped_are_rejected(self):
        for names, outcome in [(list(EXPECTED)[:1], None), (list(EXPECTED)*2, None),
                               (EXPECTED, 'failure'), (EXPECTED, 'error'), (EXPECTED, 'skipped')]:
            with self.subTest(names=names, outcome=outcome), tempfile.TemporaryDirectory() as directory:
                path = Path(directory)
                self.report(path, names, outcome)
                with self.assertRaises(ValueError):
                    verify(path)

    def test_required_gate_and_focus_observation(self):
        workflow = (ROOT / '.github/workflows/futox-qualification.yml').read_text()
        self.assertIn('needs: [source, android, warm, collection-build, collection-instrumentation, collection-evidence, collection-compatibility]', workflow)
        self.assertIn('test "$COLLECTION_RESULT" = success', workflow)
        self.assertIn('test "$EVIDENCE_RESULT" = success', workflow)
        self.assertIn('collection-instrumentation.sh', workflow)
        focus = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/collections/ui/CollectionRestoration.kt').read_text()
        self.assertIn('while (!isVisible(request.recordId, index))', focus)
        self.assertIn('onFocusChanged { focused = it.isFocused }', focus)
        self.assertIn('if (focused) break', focus)

    def test_managed_emulator_and_independent_gate_in_both_routes(self):
        for filename, following in (('futox-qualification.yml', 'required'), ('futox-upstream.yml', 'publish')):
            with self.subTest(filename=filename):
                workflow = (ROOT / '.github/workflows' / filename).read_text()
                build, rest = workflow.split('\n  collection-build:', 1)[1].split('\n  collection-instrumentation:', 1)
                job, gate = rest.split('\n  ' + following + ':', 1)
                self.assertIn('collection-instrumentation.sh prepare', build)
                self.assertIn('collection_build.py seal', build)
                for token in ('ReactiveCircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d',
                              'api-level: 35', 'force-avd-creation: true', 'emulator-boot-timeout: 600',
                              'collection_build.py restore', 'collection-instrumentation.sh preflight',
                              'collection-instrumentation.sh run', 'collection-instrumentation.sh verify'):
                    self.assertIn(token, job)
                self.assertNotIn('collection-instrumentation.sh prepare', job)
                self.assertLess(job.index('collection_build.py restore'), job.index('android-emulator-runner@'))
                self.assertLess(job.index('collection-instrumentation.sh run'), job.index('collection-instrumentation.sh verify'))
                self.assertIn('collection-instrumentation', gate)
        script = (ROOT / 'futox/sync/collection-instrumentation.sh').read_text()
        self.assertNotIn('avdmanager', script)
        self.assertNotIn('wait-for-device', script)
        self.assertNotIn(':connectedUnstableDebugAndroidTest', script)
        self.assertIn('collection_isolated.py run "$evidence" "$attempt"', script)
        self.assertIn('collection_isolated.py verify "$evidence" "$attempt"', script)
        self.assertNotIn('./gradlew', script.split('\n    run)', 1)[1].split('\n    verify)', 1)[0])
        self.assertIn('cmp "$evidence/apk-pair.txt" "$evidence/apk-pair-after.txt"', script)
        self.assertIn('cmp "$RUNNER_TEMP/collection-inputs.json" "$RUNNER_TEMP/collection-post-inputs.json"', script)

    def test_detached_checkout_passes_exact_version_metadata_to_gradle(self):
        script = ROOT / 'futox/sync/collection-instrumentation.sh'
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            repo = root / 'repo'
            repo.mkdir()
            def git(*args):
                return subprocess.check_output(['git', *args], cwd=repo, text=True).strip()
            git('init', '-b', 'fixture')
            git('-c', 'user.name=Fixture', '-c', 'user.email=fixture@example.invalid',
                '-c', 'commit.gpgsign=false', 'commit', '--allow-empty', '-m', 'fixture')
            sha = git('rev-parse', 'HEAD')
            git('checkout', '--detach', sha)
            gradle = repo / 'gradlew'
            gradle.write_text('#!/bin/sh\n'
                              'if [ "$2" = "--version" ]; then printf "Gradle 8.14.3\\n"; exit 0; fi\n'
                              'printf "%s|%s|%s\\n" "$VERSION_CODE" "$VERSION_NAME" "$BRANCH_NAME"\n'
                              'exit 7\n')
            gradle.chmod(0o755)
            env = dict(os.environ, GITHUB_ACTIONS='true', RUNNER_OS='Linux',
                       TERMUX_VERSION='', EXPECTED_SHA=sha, ANDROID_HOME=str(root / 'sdk'),
                       RUNNER_TEMP=str(root), VERSION_CODE='-1',
                       VERSION_NAME='ambient', BRANCH_NAME='ambient')
            result = subprocess.run(['bash', str(script), 'prepare'], cwd=repo, env=env,
                                    capture_output=True, text=True, timeout=30)
            self.assertEqual(result.returncode, 7, result.stderr)
            evidence = root / 'collection-evidence'
            self.assertIn('1|0.0.0-futox-ci|custom', (evidence / 'assemble.log').read_text())
            self.assertEqual((evidence / 'version-metadata.txt').read_text(),
                             f'source={sha}\nVERSION_CODE=1\nVERSION_NAME=0.0.0-futox-ci\nBRANCH_NAME=custom\n')
            self.assertEqual((evidence / 'state.txt').read_text(), 'NOT_RUN\n')
            # A mismatched receipt must fail before ADB, Gradle or verification.
            (evidence / 'version-metadata.txt').write_text('incorrect metadata\n')
            for action in ('preflight', 'run', 'verify'):
                with self.subTest(action=action):
                    result = subprocess.run(['bash', str(script), action], cwd=repo, env=env,
                                            capture_output=True, text=True, timeout=30)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn('differ', result.stderr + result.stdout)

    def test_debug_palette_observation_requires_local_opt_in(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        marker = '    @Test fun privateSearchAppliedSelectionPalette() {'
        self.assertEqual(test.count(marker), 1)
        self.assertIn('    @OptIn(DebugOnly::class)\n' + marker, test)
        body = test.split(marker, 1)[1].split('@Test fun ', 1)[0]
        self.assertIn('.debugPrivateFieldColors()', body)
        for assertion in ('CollectionContrast.ratio(ink, fill) >= 4.5',
                          'CollectionContrast.ratio(ink, highlight) >= 4.5',
                          'CollectionContrast.ratio(highlight, fill) >= 3.0'):
            self.assertIn(assertion, body)
        self.assertNotIn('@file:OptIn(DebugOnly::class)', test)
        source = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/ActionTextEdit.kt').read_text()
        self.assertIn('@DebugOnly\n    internal fun debugPrivateFieldColors()', source)

    def test_fixture_provider_independent_process_uses_platform_apis(self):
        directory = ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections'
        self.assertFalse((directory / 'LifecycleDocumentFixtureProvider.kt').exists())
        provider = (directory / 'LifecycleDocumentFixtureProvider.java').read_text()
        self.assertNotIn('import kotlin.', provider)
        self.assertIn('extends ContentProvider', provider)
        self.assertIn('StandardCharsets.UTF_8', provider)
        self.assertIn('getCallingPackage()', provider)
        for token in ('"open-block"', '"read-block"', '"write-block"', '"readback"',
                      'signal.throwIfCanceled()', 'state.release.countDown()', 'state.closePeer()'):
            self.assertIn(token, provider)
        manifest = (ROOT / 'tests/AndroidManifest.xml').read_text()
        self.assertIn('org.futo.inputmethod.latin.uix.collections.LifecycleDocumentFixtureProvider', manifest)
        self.assertIn('org.futo.inputmethod.latin.tests.lifecycle-documents', manifest)

    def test_native_recipient_fixture_and_structural_diagnostics(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        body = test.split('private fun withImeEditor(', 1)[1].split('private fun tree(', 1)[0]
        for token in ('onView(allOf(isAssignableFrom(EditText::class.java)', 'withHint("multi lines none")',
                      '.perform(nativeClick(), replaceText("recipient sentinel "))', 'activity.currentFocus as? EditText',
                      'editor.hint?.toString() == "multi lines none"',
                      'editor.text.toString() == "recipient sentinel "',
                      'editor.setSelection(editor.text.length)',
                      'editor.selectionStart == editor.text.length && editor.selectionEnd == editor.text.length',
                      'windowNode(AccessibilityWindowInfo.TYPE_INPUT_METHOD)', 'block()'):
            self.assertIn(token, body)
        self.assertLess(body.index('editor.setSelection('), body.index('block()'))
        summary = test.split('private fun windowSummary()', 1)[1].split('private fun node(', 1)[0]
        for token in ('targetNodes=', 'visible=', 'editable=', 'clickable='):
            self.assertIn(token, summary)
        for token in ('.text', 'contentDescription', 'dumpWindowHierarchy', 'takeScreenshot'):
            self.assertNotIn(token, summary)
        card = test.split('private fun visibleCard(', 1)[1].split('private fun assertTouchTarget(', 1)[0]
        self.assertIn('By.textContains(label).pkg(context.packageName)', card)
        self.assertIn('candidate.applicationPackage != context.packageName', card)
        self.assertIn('candidate.isClickable && !candidate.visibleBounds.isEmpty', card)

    def test_hosted_foreground_preparation_preserves_lock_scenarios(self):
        script = (ROOT / 'futox/sync/collection-instrumentation.sh').read_text()
        run = script.split('\n    run)', 1)[1].split('\n    verify)', 1)[0]
        for token in ('getprop ro.kernel.qemu', 'getprop ro.product.cpu.abi', 'shell id -u',
                      'svc power stayon true', 'screen_off_timeout 1800000',
                      'settings get global stay_on_while_plugged_in', 'KEYCODE_WAKEUP',
                      'wm dismiss-keyguard', 'cmd statusbar collapse',
                      'collection_isolated.py run', 'capture_foreground before'):
            self.assertIn(token, run)
        self.assertLess(run.index('getprop ro.kernel.qemu'), run.index('svc power stayon true'))
        self.assertLess(run.index('capture_foreground before'), run.index('collection_isolated.py run'))
        self.assertNotIn('locksettings', run)
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        setup = test.split('@Before fun prepareInteractiveTest()', 1)[1].split('@After fun restoreInteractiveTest()', 1)[0]
        for token in ('if (hostedEmulator)', 'getprop ro.kernel.qemu', 'id -u', 'device.wakeUp()',
                      'check(foregroundReady())', 'FLAG_RETRIEVE_INTERACTIVE_WINDOWS'):
            self.assertIn(token, setup)
        self.assertLess(setup.index('getprop ro.kernel.qemu'), setup.index('device.wakeUp()'))
        ready = test.split('private fun foregroundReady()', 1)[1].split('@Before', 1)[0]
        for token in ('power.isInteractive', '!keyguard.isKeyguardLocked', '!keyguard.isDeviceLocked',
                      'LocalCollections.unlocked(context)'):
            self.assertIn(token, ready)
        self.assertIn('device.sleep()', test)
        self.assertIn('originalAutomationFlags = null', test)
        summary = test.split('private fun windowSummary()', 1)[1].split('private fun node(', 1)[0]
        for token in ('interactive=', 'keyguardLocked=', 'deviceLocked=', 'activeRootIsTarget=', 'automationFlags='):
            self.assertIn(token, summary)

    def test_aosp_admission_and_bounded_fresh_recovery(self):
        for filename, following in (('futox-qualification.yml', 'required'), ('futox-upstream.yml', 'publish')):
            workflow = (ROOT / '.github/workflows' / filename).read_text()
            job = workflow.split('\n  collection-instrumentation:', 1)[1].split('\n  ' + following + ':', 1)[0]
            self.assertEqual(job.count('target: default'), 2)
            self.assertEqual(job.count('ram-size: 4096M'), 2)
            self.assertIn('avd-name: futox-collection-hf16-1', job)
            self.assertIn('avd-name: futox-collection-hf16-2', job)
            self.assertIn("if: steps.admission_recovery.outputs.retry == 'true'", job)
            self.assertIn('test ! -e "$evidence/test-started.txt"', job)
            self.assertNotIn('continue-on-error:', job)
        script = (ROOT / 'futox/sync/collection-instrumentation.sh').read_text()
        run = script.split('\n    run)', 1)[1].split('\n    verify)', 1)[0]
        self.assertIn('system-images;android-$api;default;x86_64', script)
        self.assertLess(run.index('emulator_admission.py admit'), run.index('> "$evidence/test-started.txt"') if '> "$evidence/test-started.txt"' in run else run.index('>"$evidence/test-started.txt"'))
        self.assertIn('[[ "$rc" != 42 ]]', run)
        self.assertIn('exit 42', run)
        self.assertIn('INFRASTRUCTURE_BLOCKED', run)
        self.assertIn('EXECUTION_STARTED', run)
        self.assertIn('svc wifi disable', run)
        self.assertIn('svc data disable', run)
        self.assertIn('emulator_admission.py verify', script.split('\n    verify)', 1)[1])

    def test_hybrid_compose_is_scoped_and_retains_real_interactions(self):
        build = (ROOT / 'build.gradle').read_text()
        for dependency in ("androidTestImplementation platform('androidx.compose:compose-bom:2025.06.00')",
                           "androidTestImplementation 'androidx.compose.ui:ui-test-junit4'",
                           "androidTestImplementation 'androidx.test:runner:1.6.2'",
                           "androidTestImplementation 'androidx.test.espresso:espresso-core:3.6.1'",
                           "androidTestImplementation 'androidx.test.uiautomator:uiautomator:2.2.0'"):
            self.assertIn(dependency, build)
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        scope = test.split('private val composeScenarios = setOf(', 1)[1].split('\n    )', 1)[0]
        names = set(__import__('re').findall(r'"(\w+)"', scope))
        expected = {'privateActivityRecreationDiscardsDraft', 'sequenceDraftSurvivesLiveRotation',
                    'collectionFilterSelectionSemantics', 'sequenceCreateEntryPoints',
                    'collectionEditorSelectionAndDisabledSave', 'sequenceEditorReturnAfterReorderAndDeletion',
                    'stickerDetailsReturnAndIndependentActions'}
        self.assertEqual(names, expected)
        self.assertTrue(names < EXPECTED)
        self.assertIn('createEmptyComposeRule()', test)
        self.assertIn('if (description.methodName in composeScenarios) compose.apply(base, description) else base', test)
        self.assertNotIn('compose.setContent', test)
        self.assertNotIn('createAndroidComposeRule<', test)
        self.assertIn('fetchSemanticsNodes(atLeastOneRootRequired = false).size == 1', test)
        for name in names:
            with self.subTest(name=name):
                body = test.split('@Test fun ' + name + '()', 1)[1].split('\n    }', 1)[0]
                self.assertIn('ActivityScenario.launch<', body)
                self.assertTrue(any(token in body for token in ('composeNode(', 'composeButton(', 'replacePayload(')))
        editor = test.split('@Test fun collectionEditorSelectionAndDisabledSave()', 1)[1].split('\n    }', 1)[0]
        for token in ('assertIsNotEnabled()', 'performTouchInput { click() }',
                      'AccessibilityNodeInfo.ACTION_SET_SELECTION', 'textSelectionStart == 0',
                      'textSelectionEnd == marker.length', 'save(true)', 'save(false)',
                      'replacePayload("")', 'store.library().sequences'):
            self.assertIn(token, editor)
        filters = test.split('@Test fun collectionFilterSelectionSemantics()', 1)[1].split('\n    }', 1)[0]
        for token in ('assertIsSelected()', 'assertIsNotSelected()', 'assertHeightIsAtLeast(48.dp)',
                      'node.isSelected == selected', 'node.isChecked == selected', 'getBoundsInScreen', 'filter(R.string.futox_seq_all, true)'):
            self.assertIn(token, filters)
        for name in ('sequenceEditorReturnAfterReorderAndDeletion', 'stickerDetailsReturnAndIndependentActions'):
            body = test.split('@Test fun ' + name + '()', 1)[1].split('\n    }', 1)[0]
            self.assertIn('device.pressBack()', body)
            self.assertIn('recordOwner(', body)
            self.assertIn('{ it.isFocused }', body)
            self.assertIn('assertTouchTarget(', body)
        for name in ('stickerDocumentPickerRejectsObsoleteResult', 'sequenceDocumentPickerCancellationAndStaleResults',
                     'backupDocumentPickerCancellationAndStaleResults', 'privateSearchConfigurationAndScreenOff',
                     'sequenceManagerHardwareNavigationAfterReturn', 'stickerImeAutomaticAccessibilityFocusReturn',
                     'sequenceManagerAutomaticAccessibilityFocusReturn', 'stickerManagerAutomaticAccessibilityFocusReturn'):
            self.assertNotIn(name, names)

    def test_sticker_picker_action_owner_after_cancellation(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        body = test.split('@Test fun stickerDocumentPickerRejectsObsoleteResult()', 1)[1].split('\n    }', 1)[0]
        self.assertIn('fun choose() = appAction(R.string.futox_import_choose)', body)
        self.assertEqual(body.count('tap(choose())'), 2)
        self.assertNotIn('node(choose)', body)
        returned = body.rsplit('device.pressBack()', 1)[1]
        self.assertIn('choose()', returned)
        self.assertNotIn('tap(choose())', returned)
        self.assertLess(returned.index('choose()'), returned.index('debugPendingDocumentCode() == null'))
        self.assertIn('records.map { it.id } == before', returned)

    def test_hf22_recipient_identity_and_exact_control_owners(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        host = test.split('private fun hostText()', 1)[1].split('private fun label(', 1)[0]
        self.assertIn('scenario.onActivity', host)
        self.assertIn('filterIsInstance<EditText>()', host)
        self.assertIn('withNativeRecipient("multi lines none")', host)
        self.assertIn('it.hint?.toString() == hint', host)
        self.assertIn('withNativeRecipient("multi lines send") { other -> other.requestFocus() }', test)
        self.assertIn('awaitRecipientText("recipient sentinel fixture insertion")', test)
        self.assertIn('editor.text.toString()', host)
        self.assertNotIn('startsWith(', host)
        self.assertNotIn('isVisibleToUser', host)
        search = test.split('private fun searchWithRealKey(', 1)[1].split('private fun assertImeActionTarget(', 1)[0]
        self.assertLess(search.index('val before = hostText()'), search.index('setNodeText('))
        self.assertEqual(search.count('hostText() == before'), 2)
        opening = test.split('private fun openAction(', 1)[1].split('private fun searchField(', 1)[0]
        self.assertIn('"FutoxAction_$resource"', opening)
        self.assertIn('owners.size == 1', opening)
        self.assertIn('FLAG_REQUEST_TOUCH_EXPLORATION_MODE', test)
        self.assertIn('manager.isTouchExplorationEnabled', test)
        self.assertIn('info.flags = flags', test)
        for path in ('collections/ui/SequenceManagerScreen.kt', 'stickers/StickerManagerScreen.kt'):
            screen = (ROOT / 'java/src/org/futo/inputmethod/latin/uix' / path).read_text()
            self.assertIn('testTag = "FutoxRecordPrimary"; testTagsAsResourceId = true', screen)
        actionbar = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/ActionBar.kt').read_text()
        self.assertEqual(actionbar.count('testTag = "FutoxAction_${action.name}"'), 2)
        view = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/stickers/StickerAnimationView.kt').read_text()
        self.assertEqual(view.count('if (started && completion != null) finish()'), 2)
        self.assertIn('override fun onDetachedFromWindow() {\n        finish()', view)

    def test_hf22_search_release_returns_to_full_results_and_scoped_discovery(self):
        uix = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
        for path, start, end, current in (
            ('actions/EmojiAction.kt', 'private fun finishSequenceSearch()', 'private val sequenceTarget', 'manager::isSequenceTargetCurrent'),
            ('actions/StickerAction.kt', 'fun finishSearch()', 'fun searchActive()', 'manager.isStickerTargetCurrent(target)'),
        ):
            source = (uix / path).read_text()
            body = source.split(start, 1)[1].split(end, 1)[0]
            self.assertLess(body.index('manager.unsetInputConnection(it)'), body.index('manager.forceActionWindowAboveKeyboard(false)'))
            self.assertIn(current, body)
        for path in ('actions/emoji/SequencePanel.kt', 'actions/StickerAction.kt'):
            self.assertIn('testTag = "FutoxImeResults"; testTagsAsResourceId = true', (uix / path).read_text())
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        discovery = test.split('private fun imeResult(', 1)[1].split('private fun hostText()', 1)[0]
        self.assertIn('FutoxImeResults', discovery)
        self.assertIn('ACTION_SCROLL_FORWARD', discovery)
        self.assertIn('ACTION_SCROLL_BACKWARD', discovery)
        self.assertIn('attempts < 12', discovery)
        returned = test.split('@Test fun stickerImeAutomaticAccessibilityFocusReturn()', 1)[1].split('check(back.performAction(AccessibilityNodeInfo.ACTION_CLICK))', 1)[1].split('@Test fun ', 1)[0]
        self.assertNotIn('imeResult(', returned)
        self.assertIn('it.isAccessibilityFocused', returned)
        self.assertEqual(test.count('animationFixture(100, cycles = 12)'), 2)
        self.assertIn('KEYCODE_MOVE_END', test)
        manager = (uix / 'UixManager.kt').read_text()
        self.assertIn('Configuration(frameworkConfiguration).apply { if (locale != null) setLocale(locale) }', manager)
        self.assertIn('LocalConfiguration provides uiConfiguration', manager)
        self.assertIn('LocalResources provides resources', manager)
        self.assertIn('uiLocale.value = locale', manager)

    def test_hf22_hf05_exact_search_snapshot_and_action_discovery(self):
        uix = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
        editor = (uix / 'ActionTextEdit.kt').read_text()
        self.assertIn('snapshotPrivateQuery(): String? = view.connectionGate.access(null)', editor)
        for path in ('actions/EmojiAction.kt', 'actions/StickerAction.kt'):
            body = (uix / path).read_text()
            self.assertIn('takeIf(manager::ownsInputConnection)', body)
            self.assertIn('snapshotPrivateQuery()?.let', body)
        for path in ('actions/emoji/SequencePanel.kt', 'actions/StickerAction.kt'):
            self.assertIn('testTag = "FutoxImeRecordPrimary"; testTagsAsResourceId = true', (uix / path).read_text())
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        self.assertIn('primary.size == 1', test)
        self.assertIn('currentRecipient === priorRecipient || retained', test)
        self.assertIn('hostText() == recipientBaseline', test)
        self.assertIn('KeyEvent.KEYCODE_SHIFT_LEFT', test)
        self.assertIn('withoutBidiControls', test)
        self.assertIn('completeBackIfKeyboardDismissed(hadKeyboard, detailTitle)', test)
        back = test.split('private fun completeBackIfKeyboardDismissed(', 1)[1].split('private fun assertManagerAutomaticReturn(', 1)[0]
        self.assertIn('if (wasVisible && windowNodes', back)
        self.assertIn('TYPE_INPUT_METHOD).isEmpty()', back)
        self.assertNotIn('requestFocus(', back)
        self.assertNotIn('ACTION_ACCESSIBILITY_FOCUS', back)
        self.assertIn('FutoxCollectionBack', back)
        self.assertIn('R.string.action_keyboard_modes_go_back', back)
        screen = (uix / 'stickers/StickerManagerScreen.kt').read_text()
        self.assertIn('if (catalog == null) CollectionStatus', screen)
        self.assertIn('else LazyVerticalGrid(', screen)

    def test_hf22_hf06_accessible_filter_and_bounded_diagnostics(self):
        uix = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
        for path in ('actions/emoji/SequencePanel.kt', 'actions/StickerAction.kt'):
            self.assertIn('FutoxImeFilter_', (uix / path).read_text())
        for path in ('collections/ui/SequenceManagerScreen.kt', 'stickers/StickerManagerScreen.kt'):
            self.assertIn('FutoxManagerResults', (uix / path).read_text())
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        self.assertIn('FutoxImeFilter_FAVORITES', test)
        self.assertIn('input keycombination', test)
        self.assertIn('FutoxImeRecordManage', test)
        self.assertIn('hardware stage=shift', test)
        self.assertIn('font stage=recipient', test)
        isolated = (ROOT / 'futox/sync/collection_isolated.py').read_text()
        self.assertIn('phase-log.txt', isolated)
        self.assertIn('FutoXCollectionScenario:I', isolated)
        self.assertIn('FutoXPlayback:I', isolated)

    def test_hf22_hf08_visible_return_and_live_playback(self):
        uix = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
        screens = (uix / 'collections/ui/CollectionUi.kt').read_text()
        for token in ('FutoxCollectionBack', 'FutoxCollectionTitle', 'contentDescription = backLabel'):
            self.assertIn(token, screens)
        panel = (uix / 'actions/StickerAction.kt').read_text()
        self.assertIn('FutoxStickerDetailTitle', panel)
        self.assertIn('key(record?.id)', panel)
        self.assertIn('if (record == null) item(key = "toolbar"', panel)
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        self.assertIn('instrumentation.runOnMainSync { found = findAnimation(root)?.takeIf { it.isRunning } }', test)
        self.assertIn('reaches(first, next, true) || reaches(next, first, false)', test)
        self.assertIn('awaitFavoritesSelected()', test)
        isolated = (ROOT / 'futox/sync/collection_isolated.py').read_text()
        self.assertIn('command("shell", "logcat", "-d", "-s",', isolated)
        self.assertIn('diagnostic.stdout.splitlines()[-200:]', isolated)

    def test_labeled_action_owner_preserves_scope_and_real_focus(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        owner = test.split('private fun labeledOwners(', 1)[1].split('private fun exactLabel(', 1)[0]
        for token in ('windowNodes(type).filter(matches)', 'for (depth in 0..6)',
                      'candidate.packageName?.toString() != context.packageName',
                      'candidate.windowId != source.windowId', '!candidate.isVisibleToUser',
                      '!candidate.isEnabled', 'candidate.isClickable',
                      'AccessibilityNodeInfo.ACTION_CLICK', 'current = candidate.parent',
                      '}.distinct()', 'owners.size == 1', 'owner.refresh() && state(owner)'):
            self.assertIn(token, owner)
        opening = test.split('private fun openAction(', 1)[1].split('private fun searchField(', 1)[0]
        self.assertIn('tap(owners.single())', opening)
        self.assertIn('owners.isEmpty() && expansion.size == 1', opening)
        self.assertIn('expanded = true', opening)
        self.assertNotIn('performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)', owner + opening)
        manager = test.split('private fun assertManagerAutomaticReturn(', 1)[1].split('@Test fun ', 1)[0]
        returned = manager.split('device.pressBack()', 1)[1]
        self.assertIn('recordOwner(recordLabel) { it.isFocused }', returned)
        self.assertIn('recordOwner(recordLabel) { it.isAccessibilityFocused }', returned)
        self.assertNotIn('performAction(', returned)

    def test_hardware_routing_and_automatic_focus_observation(self):
        ime = (ROOT / 'java/src/org/futo/inputmethod/latin/LatinIME.kt').read_text()
        for event, down in [('onKeyDown', 'true'), ('onKeyUp', 'false')]:
            body = ime.split('override fun ' + event + '(', 1)[1].split('\n    }', 1)[0]
            self.assertLess(body.index(f'routePrivateHardwareKey(event, {down})'), body.index('latinIMELegacy.'))
        self.assertIn('route.target?.sendKeyEvent(event)', ime)
        self.assertIn('event.keyCode != KeyEvent.KEYCODE_TAB', ime)
        router = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/PrivateHardwareKeys.kt').read_text()
        self.assertIn('WeakReference(current)', router)
        self.assertIn('old.downTime == downTime', router)
        self.assertIn('it === old.owner.get()', router)
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        body = test.split('@Test fun stickerImeAutomaticAccessibilityFocusReturn()', 1)[1].split('@Test fun ', 1)[0]
        returned = body.split('check(back.performAction(AccessibilityNodeInfo.ACTION_CLICK))', 1)[1]
        self.assertIn('it.isAccessibilityFocused', returned)
        self.assertNotIn('assertAccessibilityFocus(', returned)
        self.assertNotIn('ACTION_ACCESSIBILITY_FOCUS', returned)
        manager = test.split('private fun assertManagerAutomaticReturn(', 1)[1].split('@Test fun ', 1)[0]
        returned = manager.split('device.pressBack()', 1)[1]
        self.assertIn('it.isAccessibilityFocused', returned)
        self.assertNotIn('ACTION_ACCESSIBILITY_FOCUS', returned)
        self.assertIn('settings put system font_scale', test)
        self.assertIn('finally { setFontScale(original) }', test)
        self.assertIn('false to 3f, true to 4f', test)

    def test_real_ime_scenarios_required_and_privacy_guards(self):
        self.assertEqual(EXPECTED, {'collectionLocalizedResourceFormatting', 'privateSearchRtlDirectionAndQueryIntegrity', 'stickerManagerAnimationLifecycle', 'stickerImeAnimationLifecycle', 'sharedStickerPreviewCacheAcrossSurfaces', 'sharedStickerPreviewCacheIntegrityAndRevocation', 'collectionEditorSelectionAndDisabledSave', 'privateSearchAppliedSelectionPalette', 'collectionFilterSelectionSemantics', 'sequenceEditorReturnAfterReorderAndDeletion',
            'stickerDetailsReturnAndIndependentActions', 'sequenceImePrivateSearchAndRecipientContinuity',
            'stickerImePrivateSearchAndPreviewReturn', 'privateSearchReleaseRejectsStaleConnections',
            'privateSearchConfigurationAndScreenOff', 'privateSearchHardwareKeysAndNavigation',
            'privateSearchLargeFontConfiguration', 'stickerImeAutomaticAccessibilityFocusReturn',
            'sequenceManagerHardwareNavigationAfterReturn', 'sequenceManagerAutomaticAccessibilityFocusReturn',
            'stickerManagerAutomaticAccessibilityFocusReturn', 'stickerDocumentPickerRejectsObsoleteResult', 'sequenceDraftSurvivesLiveRotation', 'sequenceDocumentPickerCancellationAndStaleResults', 'backupDocumentPickerCancellationAndStaleResults', 'sequenceImeRemountRetainsFilterAndQuery', 'stickerImeRemountRetainsFilterAndPreview', 'privateDocumentProviderTransfersAndRevocation', 'privateActivityRecreationDiscardsDraft', 'sequenceCreateEntryPoints'})
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        for name in EXPECTED:
            self.assertIn('@Test fun ' + name + '()', test)
        for token in ('TYPE_INPUT_METHOD', 'TYPE_APPLICATION', 'ime enable', 'ime set',
                      'searchWithRealKey', 'ACTION_ACCESSIBILITY_FOCUS', 'isAccessibilityFocused',
                      'recipient sentinel fixture insertion', 'multi lines send', 'assertTraversalPair',
                      'assertRevoked', 'device.setOrientationLeft()', 'device.sleep()'):
            self.assertIn(token, test)
        uix = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
        editor = (uix / 'ActionTextEdit.kt').read_text()
        self.assertIn('if(!autocorrect || privateText) append("org.futo.inputmethod.latin.NoSuggestions=1,")', editor)
        panel = (uix / 'actions/StickerAction.kt').read_text()
        self.assertIn('val baseCurrent = target == null || manager.isStickerSearchTargetCurrent(target)', panel)
        self.assertIn('if (!allowed || !baseCurrent ||', panel)
        manager = (uix / 'UixManager.kt').read_text()
        self.assertIn('target.matchesBase(latinIME.getBaseInputEditorInfo(), latinIME.getBaseInputConnection(), latinIME.sequenceEditorEpoch)', manager)
        self.assertIn('if (!LocalCollections.unlocked(latinIME) || latinIME.isInputConnectionOverridden) return null', manager)

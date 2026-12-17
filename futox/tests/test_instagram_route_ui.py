"""Source wiring checks; not evidence of an Android build or live HookLab delivery."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'


class InstagramRouteUiTests(unittest.TestCase):
    def setUp(self):
        self.panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.labels = (UIX / 'actions/InstagramRouteLabels.kt').read_text()
        self.policy = (UIX / 'stickers/StickerDeliveryPolicy.kt').read_text()
        self.presentation = (UIX / 'stickers/InstagramRoutePresentation.kt').read_text()

    def test_editor_status_independent_from_selected_media(self):
        self.assertIn('item(key = "instagram-status"', self.panel)
        self.assertLess(self.panel.index('item(key = "instagram-status"'), self.panel.index('if (record == null) {'))
        self.assertIn('it.packageName == StickerDeliveryPolicy.INSTAGRAM_PACKAGE', self.panel)
        self.assertIn('captured.capability.nativeEditorStatus()', self.panel)
        self.assertIn('reviewNativeEditor(initial, searchActive(), current, matches)', self.panel)
        self.assertIn('manager.captureStickerTarget()?.let(captured::matchesNative) == true', self.panel)
        self.assertIn('initial == NativeEditorStatus.READY && !searchActive() && current', self.panel)

    def test_diagnostics_do_not_authorize_delivery(self):
        self.assertIn('mediaStatus == NativeMediaStatus.READY && target?.acceptsNative(record) == true', self.panel)
        start = self.panel.index('fun send(record:')
        send = self.panel[start:self.panel.index('    if (!allowed || (!searchActive()', start)]
        for guard in ('!target.acceptsNative(record)', '!manager.isStickerTargetCurrent(target)',
                      'manager.captureStickerTarget()?.let(target::matchesNative) != true',
                      'target.accepts(record.media.format.mime, record.media.animated)',
                      'StickerShareProvider.prepare(context, record, target.capability, ::sessionAuthorized, native)'):
            self.assertIn(guard, send)
        self.assertEqual(send.count('manager.deliverNativeSticker('), 1)
        self.assertEqual(send.count('manager.deliverSticker('), 1)
        self.assertIn('if (native) manager.deliverNativeSticker', send)
        self.assertIn('onClick = { send(record) }', self.panel)
        self.assertIn('onClick = { send(record, native = true) }', self.panel)

    def test_outcomes_and_fail_closed_dispatch(self):
        self.assertLess(self.panel.index('dispatchAttempted = true'), self.panel.index('val result = if (native)'))
        self.assertIn('if (sessionAuthorized()) revoke()', self.panel)
        self.assertIn('if (!searchState.mounts.beginOperation(mount)) return', self.panel)
        self.assertIn('searchState.mounts.finishOperation(mount)', self.panel)
        self.assertIn('} else if (authorized()) preparationFailed = true', self.panel)
        self.assertIn('if (!accepted) capability.get()?.let { StickerShareProvider.revoke', self.panel)
        self.assertIn('deliveryFeedback(result, native)', self.panel)
        self.assertIn('StickerDeliveryResult.ACCEPTED_BY_EDITOR -> if (native)', self.labels)
        for outcome in ('REJECTED_BY_EDITOR', 'UNSUPPORTED', 'STALE_TARGET', 'LOCKED', 'INVALID_CONTENT', 'ERROR'):
            self.assertIn('StickerDeliveryResult.' + outcome + ' ->', self.labels)

    def test_status_privacy_and_nonpersistent_ui(self):
        for forbidden in ('nativeToken', 'nativeEditorToken', 'INSTAGRAM_SIGNER', 'rememberSaveable', 'Log.'):
            self.assertNotIn(forbidden, self.panel + self.labels + self.presentation)
        self.assertIn('showIntegration = false; preparationFailed = false', self.panel)
        self.assertIn('SequenceLockObserver(context) { revoke() }', self.panel)
        self.assertIn('liveRegion = LiveRegionMode.Polite', self.panel)
        self.assertNotIn('grantUriPermission(', self.panel + self.presentation)

    def test_resource_labels_and_uncertainty(self):
        resources = ET.parse(ROOT / 'java/res/values/strings-futox-oui10.xml').getroot()
        strings = {x.get('name'): x.text for x in resources}
        self.assertEqual(set(strings), set(re.findall(r'R\.string\.(futox_ig_status_\w+)', self.panel + self.labels)))
        self.assertTrue(all(strings.values()))
        self.assertIn('%1$s', strings['futox_ig_status_reviewed_version'])
        self.assertIn('recipient delivery is not confirmed', strings['futox_ig_status_result_native_accepted'])
        self.assertIn('No editor request was made', strings['futox_ig_status_prepare_failed'])
        self.assertIn('Check the chat', strings['futox_ig_status_result_error'])

    def test_jvm_registration(self):
        checks = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/InstagramRouteChecks.kt').read_text()
        wrapper = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/InstagramRouteTest.kt').read_text()
        main = (ROOT / 'futox/tests/kotlin/InstagramRouteChecksMain.kt').read_text()
        for name in ('editorReasons', 'diagnosticMatchesActualGate', 'liveSessionReview', 'mediaReasonsAndBoundaries', 'mediaMatchesActualGate', 'independentStandardRoute'):
            self.assertIn('fun '+name+'(', checks)
            self.assertIn('@Test fun '+name+'(', wrapper)
            self.assertIn('::'+name, main)


if __name__ == '__main__':
    unittest.main()

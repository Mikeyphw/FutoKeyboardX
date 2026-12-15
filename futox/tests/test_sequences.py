"""Structural integration checks; JVM behavior is qualified by SequenceChecks."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'java/src/org/futo/inputmethod'
UIX = JAVA / 'latin/uix'
ANDROID = '{http://schemas.android.com/apk/res/android}'


class SequenceIntegrationTests(unittest.TestCase):
    def test_category_and_explicit_insertion_route(self):
        action = (UIX / 'actions/EmojiAction.kt').read_text()
        panel = (UIX / 'actions/emoji/SequencePanel.kt').read_text()
        manager = (UIX / 'UixManager.kt').read_text()
        ime = (JAVA / 'engine/IMEManager.kt').read_text()
        self.assertIn('SequencePanel(manager, sequenceTarget.value', action)
        self.assertIn('sequenceTarget.value = manager.captureSequenceTarget()', action)
        self.assertIn('privateText = true', action)
        self.assertIn('if (!childAuthorized() || editingSearch || target == null || revoked) return', panel)
        self.assertIn('manager.insertSequence(target, record.text)', panel)
        self.assertIn('if (target.recordRecent)', panel)
        self.assertIn('!latinIME.isInputConnectionOverridden && isSequenceTargetCurrent(target)', manager)
        self.assertIn('target.matches(latinIME.getBaseInputEditorInfo(), latinIME.getBaseInputConnection(), latinIME.sequenceEditorEpoch)', manager)
        route = ime.split('fun commitSequenceText(', 1)[1].split('private fun startIme', 1)[0]
        self.assertEqual(route.count('connection.commitText(it, 1)'), 1)
        for forbidden in ('sendKeyEvent', 'performEditorAction', 'typeTextSurroundedByWhitespace', 'ClipboardManager'):
            self.assertNotIn(forbidden, route)

    def test_external_share_scope_and_private_storage(self):
        manifest = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot()
        activities = {a.get(ANDROID + 'name'): a for a in manifest.findall('application/activity')}
        manager = activities['.uix.collections.SequenceManagerActivity']
        share = activities['.uix.collections.SequenceShareActivity']
        self.assertEqual(manager.get(ANDROID + 'exported'), 'false')
        self.assertEqual(share.get(ANDROID + 'exported'), 'true')
        self.assertEqual([x.get(ANDROID + 'name') for x in share.findall('intent-filter/action')], ['android.intent.action.SEND'])
        self.assertEqual({x.get(ANDROID + 'mimeType') for x in share.findall('intent-filter/data')}, {'text/plain', 'application/json'})
        storage = (UIX / 'collections/LocalCollections.kt').read_text()
        self.assertIn('app.noBackupFilesDir', storage)
        self.assertIn('check(!app.isDeviceProtectedStorage)', storage)
        activity = (UIX / 'collections/SequenceManagerActivity.kt').read_text()
        self.assertIn('FLAG_SECURE', activity)
        self.assertIn('intent.getCharSequenceExtra(Intent.EXTRA_TEXT)', activity)
        self.assertNotIn('Intent.EXTRA_STREAM', activity)
        self.assertNotIn('takePersistableUriPermission', activity)

    def test_all_new_locales_have_complete_matching_string_ids(self):
        res = ROOT / 'java/res'
        files = sorted(res.glob('values*/strings-futox-sequences.xml'))
        self.assertEqual(len(files), 92)
        def strings(path):
            return {x.get('name'): ''.join(x.itertext()) for x in ET.parse(path).getroot() if x.tag == 'string'}
        expected = strings(res / 'values/strings-futox-sequences.xml')
        self.assertEqual(len(expected), 12)
        for file in files:
            localized = strings(file)
            self.assertEqual(localized.keys(), expected.keys(), str(file))
            self.assertTrue(all(v.strip() for v in localized.values()), str(file))
        used = set()
        for file in [UIX / 'actions/EmojiAction.kt', UIX / 'actions/emoji/SequencePanel.kt', UIX / 'collections/SequenceManagerActivity.kt', UIX / 'collections/ui/SequenceManagerScreen.kt', UIX / 'collections/ui/SequenceDialogs.kt']:
            used.update(re.findall(r'R\.string\.(futox_seq_\w+)', file.read_text()))
        self.assertEqual(used, expected.keys())

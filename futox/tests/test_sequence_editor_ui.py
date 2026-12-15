"""OUI03 wiring and privacy checks. Hosted Compose and device interaction are separate gates."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COL = ROOT / 'java/src/org/futo/inputmethod/latin/uix/collections'
ACTIVITY = COL / 'SequenceManagerActivity.kt'
DIALOGS = COL / 'ui/SequenceDialogs.kt'
HOST = COL / 'ui/CollectionUi.kt'


class SequenceEditorUiTests(unittest.TestCase):
    def test_complete_dialog_migration(self):
        activity, dialogs = ACTIVITY.read_text(), DIALOGS.read_text()
        for legacy in ('android.app.AlertDialog', 'AlertDialog.Builder', 'android.widget.EditText', 'LinearLayout(', 'ListView(', 'ScrollView('):
            self.assertNotIn(legacy, activity)
        for kind in ('Choice', 'Confirmation', 'Name', 'Editor', 'ImportPreview'):
            self.assertIn('is SequencePrompt.' + kind, dialogs)
            self.assertIn('SequencePrompt.' + kind + '(', activity)
        for widget in ('CollectionScreen(', 'CollectionBody(', 'OutlinedTextField(', 'OutlinedCard(', 'LazyColumn(', 'LazyRow(', 'FilterChip(', 'Button(enabled = valid', 'Modifier.imePadding()', 'BackHandler(onBack = cancel)'):
            self.assertIn(widget, dialogs)
        self.assertIn('futox_editor_save', dialogs)
        self.assertIn('futox_editor_preview', dialogs)

    def test_exact_values_and_destination(self):
        activity, dialogs = ACTIVITY.read_text(), DIALOGS.read_text()
        self.assertIn('SequenceDraft(label, text, prompt.record?.favorite ?: false)', dialogs)
        self.assertIn('validSequenceEditorLabel(label)', dialogs)
        self.assertIn('validSequenceEditorText(text)', dialogs)
        self.assertIn('it.length <= SequenceRecord.MAX_TEXT', dialogs)
        self.assertIn('SequenceManagerActivity.shortPreview(text)', dialogs)
        self.assertNotIn('.trim()', dialogs)
        self.assertIn('if (prompt.record == null)', dialogs)
        self.assertIn('store.createSequence(draft.label, draft.text, destination)', activity)
        self.assertIn('store.editSequence(record, draft.label, draft.text)', activity)
        self.assertIn('store.createCollectionForSequence(record, source, name)', activity)
        self.assertIn('require(destination == null || store.snapshot().any { it.id == destination })', activity)
        self.assertIn('store.importSequences(drafts, destination)', activity)

    def test_identity_and_error_handling(self):
        activity = ACTIVITY.read_text()
        resolve = activity.split('private fun resolvePrompt', 1)[1].split('private inline fun managerAction', 1)[0]
        self.assertLess(resolve.index('prompt !== expected'), resolve.index('action()'))
        self.assertLess(resolve.index('if (!available())'), resolve.index('action()'))
        self.assertLess(resolve.index('if (!retainOnFailure) prompt = null'), resolve.index('action()'))
        self.assertIn('failure is IllegalArgumentException', resolve)
        self.assertLess(resolve.rindex('if (prompt === expected) prompt = null'), resolve.rindex('safely { showLibrary() }'))
        self.assertIn('if (prompt != null) return', activity)
        self.assertIn('if (prompt === expected) prompt = null', activity)
        self.assertIn('if (current != null) key(current)', activity)
        self.assertNotIn('showLibrary()', activity.split('private fun edit(', 1)[1].split('private fun sequenceMenu(', 1)[0])

    def test_private_drafts_and_dialog_windows(self):
        activity, dialogs, host = ACTIVITY.read_text(), DIALOGS.read_text(), HOST.read_text()
        self.assertIn('prompt = null', activity.split('private fun clearPrivateState()', 1)[1])
        self.assertIn('LocalSaveableStateRegistry provides null', host)
        self.assertNotIn('rememberSaveable(', dialogs)
        self.assertIn('DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)', dialogs)
        self.assertIn('text = { PrivateDialogBody(content) }', dialogs)
        self.assertIn('view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS', host)
        self.assertIn('view.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS', host)
        self.assertEqual(dialogs.count('PrivateCollectionInput {'), 3)
        self.assertIn('IME_FLAG_NO_PERSONALIZED_LEARNING', host)
        self.assertIn('TYPE_TEXT_FLAG_NO_SUGGESTIONS', host)

    def test_editor_resources_match_existing_roster(self):
        res = ROOT / 'java/res'
        files = list(res.glob('values*/strings-futox-editor.xml'))
        self.assertEqual({p.parent for p in files}, {p.parent for p in res.glob('values*/strings-futox-sequences.xml')})
        self.assertEqual(len(files), 92)
        expected = {'futox_editor_save', 'futox_editor_preview', 'futox_editor_invalid'}
        for path in files:
            resources = {x.get('name'): x.text for x in ET.parse(path).getroot()}
            self.assertEqual(set(resources), expected)
            self.assertTrue(all(resources.values()))
        for locale in ('values-nb', 'values-nb-rNO'):
            self.assertIn('Lagre', (res / locale / 'strings-futox-editor.xml').read_text())


if __name__ == '__main__':
    unittest.main()

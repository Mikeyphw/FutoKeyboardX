"""OUI08 source wiring. Compose compilation and device interaction are separate gates."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
ACTIONS = ROOT / 'java/src/org/futo/inputmethod/latin/uix/actions'
PANEL = ACTIONS / 'emoji/SequencePanel.kt'
HOST = ACTIONS / 'EmojiAction.kt'


class SequencePanelUiTests(unittest.TestCase):
    def setUp(self):
        self.panel = PANEL.read_text()
        self.host = HOST.read_text()

    def test_adaptive_scrollable_layout_and_real_selected_filters(self):
        for token in ('GridCells.Adaptive(geometry.gridCell(160f).dp)', 'LazyVerticalGrid(', 'GridItemSpan(maxLineSpan)',
                      'LazyRow(', 'FilterChip(selected =', 'OutlinedCard(', 'key = { "sequence-${it.id}" }',
                      'remember(state, selection, query)', 'SequencePanelSelection(SequenceFilter.COLLECTION, group.id)'):
            self.assertIn(token, self.panel)
        self.assertNotIn('rememberSaveable', self.panel)

    def test_explicit_insertion_and_separate_management(self):
        self.assertEqual(self.panel.count('manager.insertSequence(target, record.text)'), 1)
        self.assertIn('onClick = onInsert, onLongClick = onManage', self.panel)
        management = self.panel.split('private fun SequencePanelCard(', 1)[1].split('CollectionIconButton(onClick = onManage, enabled = enabled, modifier = Modifier.semantics {', 1)[1].split('}) { Icon(Icons.Default.MoreVert, null) }', 1)[0]
        for token in ('traversalIndex = 1f', 'contentDescription = manageLabel',
                      'testTag = "FutoxImeRecordManage"', 'testTagsAsResourceId = true'):
            self.assertIn(token, management)
        self.assertNotIn('onInsert', management)
        self.assertIn('SequenceManagerActivity.MODE_MENU', self.panel)
        insert = self.panel.split('fun insert(record:', 1)[1].split('fun clearRecents()', 1)[0]
        for guard in ('if (!actionAuthorized() || target == null || revoked) return',
                      'if (!manager.isSequenceTargetCurrent(target)) { revoke(); return }',
                      'if (record !in presentSequencePanel(store.library(), selection, currentQuery()).rows)', 'SequenceInsertResult.ACCEPTED', 'if (target.recordRecent)',
                      'if (manager.isSequenceTargetCurrent(target)) store.withAuthorization({ childAuthorized() && manager.isSequenceTargetCurrent(target) }) { it.recordSequenceUse(record) }'):
            self.assertIn(guard, insert)
        self.assertLess(insert.index('SequenceInsertResult.ACCEPTED'), insert.index('it.recordSequenceUse(record)'))
        for forbidden in ('commitText(', 'typeText(', 'sendKeyEvent(', 'performEditorAction(', 'ClipboardManager'):
            self.assertNotIn(forbidden, self.panel)

    def test_search_and_revocation(self):
        self.assertIn('ActionTextEditor(text = sequenceSearch, modifier = Modifier.fillMaxWidth().heightIn(min = editorHeight),', self.host)
        self.assertIn('val enabled = !editingSearch', self.panel)
        self.assertIn('onRevoked()', self.panel)
        revoke = self.panel.split('fun revoke()', 1)[1].split('fun refresh()', 1)[0]
        for token in ('revoked = true', 'library = null', 'selection = SequencePanelSelection()', 'confirmClear = false',
                      'onRevoked()', 'manager.closeActionWindow()'):
            self.assertIn(token, revoke)
        self.assertIn('SequenceLockObserver(context) { revoke() }', self.panel)
        self.assertIn('onDispose { childOpen.set(false); observer?.close() }', self.panel)
        self.assertIn('LaunchedEffect(target, current)', self.panel)
        clear = self.host.split('private fun clearSequenceState()', 1)[1].split('@Composable', 1)[0]
        for token in ('sequences.value = false', 'sequenceSearch.value = ""', 'sequenceSearchEditing.value = false',
                      'sequenceTarget.value = null'):
            self.assertIn(token, clear)
        self.assertIn('::clearSequenceState, browse,', self.host)

    def test_recent_confirmation_and_privacy_feedback(self):
        self.assertIn('onClick = { if (actionAuthorized() && selection.filter == SequenceFilter.RECENT) confirmClear = true }', self.panel)
        self.assertIn('if (!actionAuthorized() || !confirmClear || target == null || revoked', self.panel)
        self.assertEqual(self.panel.count('clearSequenceRecents()'), 1)
        self.assertIn('if (target?.recordRecent == false)', self.panel)
        self.assertIn('futox_panel_history_failed', self.panel)
        self.assertIn('liveRegion = LiveRegionMode.Polite', self.panel)
        self.assertIn('onClickLabel = insertLabel, onLongClickLabel = manageLabel', self.panel)
        self.assertIn('SequenceManagerActivity.shortPreview(record.text)', self.panel)

    def test_resource_ids_and_format(self):
        path = ROOT / 'java/res/values/strings-futox-oui08.xml'
        values = {node.get('name'): node.text for node in ET.parse(path).getroot()}
        used = set(re.findall(r'R\.string\.(futox_panel_\w+)', self.panel + self.host))
        self.assertEqual(used, values.keys())
        self.assertTrue(all(values.values()))
        self.assertIn('%1$d', values['futox_panel_results'])

    def test_shared_jvm_and_hosted_registration(self):
        directory = ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/actions/emoji'
        checks = (directory / 'SequencePanelChecks.kt').read_text()
        wrapper = (directory / 'SequencePanelTest.kt').read_text()
        main = (ROOT / 'futox/tests/kotlin/SequencePanelChecksMain.kt').read_text()
        for name in ('originalOrderAndUnicode', 'filterAndSearch', 'recentOrderAndAvailability',
                     'collectionMembershipAndOrdering', 'staleSelectionFallsBack', 'emptyVersusNoResults'):
            self.assertIn('fun ' + name + '(', checks)
            self.assertIn('@Test fun ' + name + '(', wrapper)
            self.assertIn('::' + name, main)


if __name__ == '__main__':
    unittest.main()

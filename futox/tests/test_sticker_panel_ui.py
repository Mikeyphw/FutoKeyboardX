"""Source boundary checks; not a substitute for hosted Compose compilation or device testing."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
PANEL = ROOT / 'java/src/org/futo/inputmethod/latin/uix/actions/StickerAction.kt'


class StickerPanelUiTests(unittest.TestCase):
    def setUp(self):
        self.ui = PANEL.read_text()

    def test_scrollable_cards_and_filters(self):
        for token in ('GridCells.Adaptive(geometry.gridCell(104f).dp)', 'GridItemSpan(maxLineSpan)', 'val browseGridState = remember { LazyGridState() }', 'val detailGridState = remember(record?.id) { LazyGridState() }',
                      'FilterChip(selected =', 'OutlinedCard(', 'onLongClick = { manage(item) }',
                      'remember(data, filter, collection, term, sort)', 'normalizeStickerPanelCollection('):
            self.assertIn(token, self.ui)
        self.assertNotIn('rememberSaveable', self.ui)

    def test_distinct_explicit_routes(self):
        self.assertEqual(self.ui.count('manager.deliverSticker('), 1)
        self.assertEqual(self.ui.count('manager.deliverNativeSticker('), 1)
        self.assertIn('if (native) manager.deliverNativeSticker', self.ui)
        self.assertIn('onClick = { send(record) }', self.ui)
        self.assertIn('onClick = { send(record, native = true) }', self.ui)
        self.assertIn('target.acceptsNative(record)', self.ui)
        self.assertIn('manager.captureStickerTarget()?.let(target::matchesNative) != true', self.ui)
        self.assertIn('if (accepted && !native && target.recordRecent', self.ui)
        self.assertIn('if (!accepted) capability.get()?.let { StickerShareProvider.revoke', self.ui)
        self.assertIn('futox_sticker_panel_native_note', self.ui)

    def test_search_and_revocation(self):
        for token in ('privateText = true', 'searchReleasing = true; editingSearch = false',
                      'afterUnOverride = { if (sessionAuthorized() && generation == searchGeneration) searchReleasing = false }', 'fun searchActive()',
                      'val enabled = !busy && !searchActive()', 'busy || searchActive() || !authorized()',
                      'SequenceLockObserver(context) { revoke() }', 'sessionOpen.set(false); revoked = true; catalog = null; selected = null',
                      'search.value = ""; editingSearch = false; searchReleasing = false'):
            self.assertIn(token, self.ui)

    def test_preview_static_grid_and_explicit_bounded_animation(self):
        self.assertIn('StickerLimits.THUMBNAIL_EDGE', self.ui)
        self.assertIn('StickerLimits.PREVIEW_EDGE', self.ui)
        self.assertIn('animationControls = enabled', self.ui)
        self.assertIn('animationControls: Boolean = false', self.ui)
        playback = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/stickers/RememberStickerPlayback.kt').read_text()
        self.assertIn('if (!canPlay) playback.stop()', playback)
        self.assertIn('delay(StickerAnimationPlan.MAX_PLAYBACK_MS)', playback)
        self.assertIn('if (playbackOwner != null) rememberStickerPlayback', self.ui)
        self.assertIn('rememberStickerPreview(context, record, edge, authorized)', self.ui)
        self.assertEqual(self.ui.count('authorized = ::sessionAuthorized'), 2)
        self.assertNotIn('pending?.recycle()', self.ui)

    def test_delete_requires_selected_and_current_session(self):
        self.assertEqual(self.ui.count('StickerLibrary.delete('), 1)
        self.assertIn('manager.requestDialog(', self.ui)
        self.assertIn('!searchActive() && selected == record', self.ui)
        self.assertIn('(target == null || manager.isStickerTargetCurrent(target))', self.ui)

    def test_resource_ids(self):
        root = ET.parse(ROOT / 'java/res/values/strings-futox-oui09.xml').getroot()
        rows = {x.get('name'): x.text for x in root}
        self.assertEqual(set(re.findall(r'R\.string\.(futox_sticker_panel_\w+)', self.ui)), set(rows))
        self.assertIn('%1$d', rows['futox_sticker_panel_count'])
        self.assertTrue(all(rows.values()))


if __name__ == '__main__':
    unittest.main()

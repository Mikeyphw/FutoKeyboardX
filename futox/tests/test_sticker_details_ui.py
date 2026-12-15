"""OUI05 wiring guards; not a substitute for hosted Compose or device tests."""
import unittest
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'

class StickerDetailsUiTests(unittest.TestCase):
    def test_private_navigation_and_selection(self):
        activity = (UIX / 'stickers/StickerManagerActivity.kt').read_text()
        screen = (UIX / 'stickers/StickerManagerScreen.kt').read_text()
        for token in ('detailId = null; selectedIds = emptySet(); managingPacks = false', 'BackHandler(', 'visibleRecords()', 'selectedIds = emptySet()', 'StickerPacksScreen(', 'StickerDetailsScreen('):
            self.assertIn(token, activity)
        for token in ('onLongClick = onSelect', 'Checkbox(', 'onSelectAll', 'onClearSelection', 'onBatch'):
            self.assertIn(token, screen)
        self.assertNotIn('rememberSaveable', activity + screen)

    def test_playback_is_explicit_and_bounded(self):
        detail = (UIX / 'stickers/StickerDetailsScreen.kt').read_text()
        grid = (UIX / 'stickers/StickerManagerScreen.kt').read_text()
        for token in ('StickerAnimationPlan.available', 'rememberStickerPlayback(context, playbackOwner', 'StickerLimits.PREVIEW_EDGE', 'StickerAnimationView(', 'canPlay && !busy', 'playback.bind(it, drawable)', 'onClick = playback::toggle', 'stickerPlaybackVisibility(playback)'):
            self.assertIn(token, detail)
        playback = (UIX / 'stickers/RememberStickerPlayback.kt').read_text()
        self.assertIn('delay(StickerAnimationPlan.MAX_PLAYBACK_MS)', playback)
        self.assertIn('if (request !== ticket) return', playback)
        self.assertIn('catch (cancelled: CancellationException)', playback)
        self.assertNotIn('animatedPreview(', grid)
        self.assertNotIn('rememberSaveable', detail)

    def test_metadata_vs_original_deletion(self):
        activity = (UIX / 'stickers/StickerManagerActivity.kt').read_text()
        store = (UIX / 'collections/CollectionStore.kt').read_text()
        for token in ('repo.read(record, ::authorized) { check(authorized()) }', 'store.applyStickerBatch(data.library, ids, change, ::authorized)', 'require(store.library() == data.library)', 'futox_sticker_batch_delete_confirm', 'futox_sticker_batch_partial'):
            self.assertIn(token, activity)
        self.assertIn('require(state == expected)', store)
        self.assertIn('stickerBatchPostimage(state, ids, change, newId)', store)

if __name__ == '__main__':
    unittest.main()

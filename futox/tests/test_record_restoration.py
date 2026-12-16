"""Source integration guards; actual focus and semantics require Android execution."""
import unittest
from pathlib import Path

UIX = Path(__file__).resolve().parents[2] / 'java/src/org/futo/inputmethod/latin/uix'

class RecordRestorationIntegrationTests(unittest.TestCase):
    def test_private_browse_state_and_current_result_keys(self):
        for activity, screen, kind in [('stickers/StickerManagerActivity.kt', 'stickers/StickerManagerScreen.kt', 'sticker'),
                                       ('collections/SequenceManagerActivity.kt', 'collections/ui/SequenceManagerScreen.kt', 'sequence')]:
            a, s = (UIX / activity).read_text(), (UIX / screen).read_text()
            self.assertIn('private val restoration = CollectionRestoration()', a)
            self.assertIn('restoration.request(record.id)', a)
            self.assertIn('state = browseState', s)
            self.assertIn('rows.map { it.id }', s)
            self.assertIn(f'it.key == "{kind}-$id" && it.index == index', s)
            self.assertIn('restoration.clear()', a[a.index('private fun clearPrivateState()'):])
            self.assertIn('collectionRecordFocus(restoration, ready, record.id', s)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('restoration.request(record.id); selected = null', panel)
        self.assertIn('records.map { it.id }', panel)
        self.assertIn('restoration.clear(); searchGeneration++', panel)

    def test_identity_checks_and_no_forced_accessibility_focus(self):
        source = (UIX / 'collections/ui/CollectionRestoration.kt').read_text()
        self.assertIn('pending = consumeRestoration(expected, pending)', source)
        self.assertIn('state.pending !== request', source)
        self.assertIn('view.isAttachedToWindow && (!requireWindowFocus || view.hasWindowFocus())', source)
        self.assertIn('requester.requestFocus()', source)
        self.assertNotIn('ACTION_ACCESSIBILITY_FOCUS', source)
        self.assertNotIn('sendAccessibilityEvent', source)
        self.assertNotIn('rememberSaveable', source)
        self.assertIn('state.consume(request)', source)

    def test_separate_actions_and_decorative_thumbnails(self):
        sticker = (UIX / 'stickers/StickerManagerScreen.kt').read_text()
        self.assertIn('ManagerThumbnail(record, null,', sticker)
        self.assertIn('Checkbox(checked = selected', sticker)
        self.assertIn('CollectionOutlinedCard(Modifier.fillMaxWidth(), selected = selected)', sticker)
        for file in ('stickers/StickerManagerScreen.kt', 'collections/ui/SequenceManagerScreen.kt'):
            s = (UIX / file).read_text()
            self.assertIn('then(focus).semantics { traversalIndex = 0f; testTag = "FutoxRecordPrimary"; testTagsAsResourceId = true }.collectionControlState(enabled).combinedClickable', s)
            self.assertIn('onClickLabel = stringResource(', s)
            self.assertIn('R.string.futox_sticker_batch_unfavorite', s)
            self.assertIn('heading(); liveRegion = LiveRegionMode.Polite', s)
        detail = (UIX / 'stickers/StickerDetailsScreen.kt').read_text()
        self.assertIn('contentDescription = previewDescription', detail)
        self.assertIn('R.string.futox_sticker_media_info', detail)

    def test_native_search_hint_and_attach_safe_focus(self):
        source = (UIX / 'ActionTextEdit.kt').read_text()
        self.assertIn('editText.addOnAttachStateChangeListener(attachListener)', source)
        self.assertIn('editText.removeOnAttachStateChangeListener(attachListener)', source)
        self.assertIn('ownsOverride?.invoke() == true', source)
        self.assertIn('if (!privateText || ownsOverride?.invoke() == true) currentOnEnter.value?.invoke()', source)
        for file in ('actions/EmojiAction.kt', 'actions/StickerAction.kt'):
            self.assertIn('placeholder = stringResource(R.string.settings_search_menu_title)', (UIX / file).read_text())

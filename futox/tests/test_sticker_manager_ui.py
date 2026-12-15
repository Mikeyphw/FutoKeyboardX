"""OUI04 source integration guards; Compose rendering and interaction need Android CI/device tests."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
ACTIVITY = UIX / 'stickers/StickerManagerActivity.kt'
SCREEN = UIX / 'stickers/StickerManagerScreen.kt'


class StickerManagerUiTests(unittest.TestCase):
    def test_adaptive_grid_and_existing_routes(self):
        activity = ACTIVITY.read_text()
        screen = SCREEN.read_text()
        self.assertIn('StickerManagerActivity : PrivateCollectionActivity()', activity)
        self.assertIn('setCollectionContent {', activity)
        for legacy in ('AlertDialog.Builder', 'setContentView(', 'LinearLayout(', 'EditText('):
            self.assertNotIn(legacy, activity)
        for component in ('GridCells.Adaptive(geometry.gridCell(148f).dp)', 'LazyVerticalGrid(', 'OutlinedCard(',
                          'IconToggleButton(', 'DropdownMenu(', 'FilterChip(', 'OutlinedTextField(',
                          'CollectionStatus(', 'CollectionNotice(', 'Modifier.imePadding()'):
            self.assertIn(component, screen)
        self.assertIn('key = { "sticker-${it.id}" }', screen)
        self.assertIn('onLongClick = onSelect', screen)
        self.assertIn('onCheckedChange = { onFavorite() }', screen)
        for route in ('StickerImportActivity.launch(this, destination)', 'CollectionBackupActivity.launch(this)',
                      'packMenu(pack)', 'recordMenu(record)', 'favorite(record)', 'it.clearStickerRecents()'):
            self.assertIn(route, activity)

    def test_live_search_filters_sort_and_import_destination(self):
        activity = ACTIVITY.read_text()
        screen = SCREEN.read_text()
        self.assertIn('catalog?.query(filter, group, query, sort).orEmpty()', screen)
        for mode in ('ALL', 'FAVORITES', 'RECENT', 'COLLECTION'):
            self.assertIn('StickerFilter.' + mode, screen)
        self.assertIn('StickerSort.entries.forEach', screen)
        self.assertIn('if (value.length <= 120) { restoration.clear(); search = value; selectedIds = emptySet() }', activity)
        self.assertIn('group = if (next == StickerFilter.COLLECTION) id else null', activity)
        self.assertIn('require(destination == null || catalog?.library?.collections?.any { it.id == destination } == true)', activity)
        self.assertIn('filter = if (destination == null) StickerFilter.ALL else StickerFilter.COLLECTION', activity)

    def test_thumbnail_bounds_and_cancellation(self):
        screen = SCREEN.read_text()
        shared = (UIX / 'stickers/RememberStickerPreview.kt').read_text()
        decoder = (UIX / 'stickers/LocalStickers.kt').read_text()
        loader = (UIX / 'stickers/StickerPreviewLoader.kt').read_text()
        self.assertIn('rememberStickerPreview(context, record, edge, authorized)', screen)
        self.assertIn('LaunchedEffect(context, record, edge)', shared)
        self.assertIn('job.isActive && currentAuthorization()', shared)
        self.assertIn('LocalStickers.preview(context, record, edge, permitted)', shared)
        self.assertIn('catch (cancelled: CancellationException) { throw cancelled }', shared)
        self.assertNotIn('.recycle()', shared)
        self.assertIn('withContext(dispatcher)', loader)
        self.assertIn('get(app).read(record, permitted, consume)', decoder)
        self.assertIn('cache.publish(ticket, permitted) { deliver(value) }', loader)
        self.assertIn('ContentScale.Fit', screen)
        self.assertIn('if (record.media.animated)', screen)
        for unsafe in ('animatedPreview(', 'BitmapFactory.decode', 'rememberSaveable(', 'takePersistableUriPermission'):
            self.assertNotIn(unsafe, screen)

    def test_lock_revocation_and_single_prompt_dispatch(self):
        activity = ACTIVITY.read_text()
        screen = SCREEN.read_text()
        self.assertLess(activity.index('window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)'), activity.index('setCollectionContent {'))
        self.assertLess(activity.index('SequenceLockObserver(this) { revoke() }'), activity.index('setCollectionContent {'))
        self.assertIn('savedInstanceState != null', activity)
        self.assertIn('worker.shutdownNow(); clearPrivateState(); revokeCollectionContent(); finish()', activity)
        self.assertIn('prompt = null; catalog = null; group = null; search = ""', activity)
        self.assertIn('if (busy || prompt != null) return', activity)
        self.assertIn('if (prompt === current && available() && !busy)', activity)
        self.assertIn('prompt = null\n                        managerAction(action)', activity)
        self.assertIn('PrivateCollectionInput {', screen)
        self.assertIn('PrivateDialog(', screen)
        self.assertIn('CollectionConfirmation(', screen)
        self.assertEqual(screen.count('PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn)'), 2)
        self.assertIn('require((it.library().stickers.details[record.id]?.favorite ?: false) == expected)', activity)
        self.assertIn('StickerLibrary.edit(this, record, ::authorized, action)', activity)
        self.assertIn('StickerLibrary.delete(this, record, ::authorized)', activity)


if __name__ == '__main__':
    unittest.main()

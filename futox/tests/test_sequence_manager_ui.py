"""OUI02 integration checks; hosted Compose and device interaction remain separate gates."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COLLECTIONS = ROOT / 'java/src/org/futo/inputmethod/latin/uix/collections'
ACTIVITY = COLLECTIONS / 'SequenceManagerActivity.kt'
SCREEN = COLLECTIONS / 'ui/SequenceManagerScreen.kt'
ANDROID = '{http://schemas.android.com/apk/res/android}'


class SequenceManagerUiTests(unittest.TestCase):
    def test_compose_screen_and_all_existing_entry_points(self):
        activity = ACTIVITY.read_text()
        screen = SCREEN.read_text()
        self.assertIn('SequenceManagerActivity : PrivateCollectionActivity()', activity)
        self.assertIn('setCollectionContent {', activity)
        self.assertIn('if (mounted) return', activity)
        self.assertNotIn('setContentView(', activity)
        for mode in ('MODE_NEW -> edit(null, lib)', 'MODE_EDIT -> if (record != null) edit(record, lib)',
                     'MODE_MOVE -> if (record != null) move(record, lib)', 'MODE_MENU -> if (record != null) sequenceMenu(record, lib)'):
            self.assertIn(mode, activity)
        for component in ('CollectionScreen(', 'LazyColumn(', 'LazyRow(', 'OutlinedCard(', 'item(key = "new-sequence")',
                          'DropdownMenu(', 'OutlinedTextField(', 'CollectionNotice(', 'CollectionStatus('):
            self.assertIn(component, screen)
        self.assertIn('onLongClick = onMenu', screen)
        self.assertIn('onCheckedChange = { onFavorite() }', screen)
        for operation in ('collectionMenu()', 'importMenu()', 'exportMenu(records)', 'CollectionBackupActivity.launch(this)',
                          'store.favoriteSequence(record, !record.favorite)', 'sequenceMenu(record)', 'edit(record)'):
            self.assertIn(operation, activity)

    def test_search_filters_and_visible_export(self):
        activity = ACTIVITY.read_text()
        screen = SCREEN.read_text()
        self.assertIn('remember(library, filter, collection, query) { library.query(filter, collection, query) }', screen)
        for name in ('ALL', 'FAVORITES', 'RECENT', 'COLLECTION'):
            self.assertIn('onFilter(SequenceFilter.' + name, screen)
        self.assertIn('selectedCollection = if (next == SequenceFilter.COLLECTION) group else null', activity)
        self.assertIn('else if (filter == SequenceFilter.COLLECTION) filter = SequenceFilter.ALL', activity)
        self.assertIn('enabled = rows.isNotEmpty()', screen)
        self.assertIn('onExport(rows)', screen)
        self.assertIn('records == store.library().query(filter, selectedCollection, query)', activity)
        self.assertIn('require(records.all { it in store.library().sequences })', activity)
        self.assertIn('key = { "sequence-${it.id}" }', screen)
        self.assertIn('SequenceManagerActivity.shortPreview(record.text)', screen)
        self.assertIn('store.importSequences(drafts, destination)', activity)
        self.assertIn('selectedCollection = destination\n            revealNewRecords(); showLibrary()', activity)
        self.assertIn('store.createSequence(draft.label, draft.text, destination)\n                selectedCollection = destination\n                revealNewRecords()', activity)
        self.assertIn('filter = if (selectedCollection == null) SequenceFilter.ALL else SequenceFilter.COLLECTION', activity)

    def test_secure_private_ui_and_no_personalization(self):
        activity = ACTIVITY.read_text()
        screen = SCREEN.read_text()
        self.assertLess(activity.index('window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)'), activity.index('setCollectionContent {'))
        self.assertLess(activity.index('SequenceLockObserver(this) { revoke() }'), activity.index('setCollectionContent {'))
        self.assertIn('DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)', (COLLECTIONS / 'ui/SequenceDialogs.kt').read_text())
        self.assertIn('private fun authorized() = !revoked', activity)
        revoke = activity[activity.index('private fun revoke()'):activity.index('override fun onDestroy()')]
        for step in ('revoked = true', 'io.shutdownNow()', 'documents.revoke()',
                     'clearPrivateState()', 'revokeCollectionContent()', 'finish()'):
            self.assertIn(step, revoke)
        state = activity[activity.index('private fun clearPrivateState()'):activity.index('private fun showLibrary()')]
        for step in ('library = SequenceLibrary()', 'selectedCollection = null', 'query = ""'):
            self.assertIn(step, state)
        host = (COLLECTIONS / 'ui/CollectionUi.kt').read_text()
        self.assertIn('PrivateCollectionInput {', screen)
        self.assertIn('InterceptPlatformTextInput(', host)
        self.assertIn('TYPE_TEXT_FLAG_NO_SUGGESTIONS', host)
        self.assertIn('IME_FLAG_NO_EXTRACT_UI', host)
        self.assertIn('if (Build.VERSION.SDK_INT >= 26)', host)
        self.assertIn('IME_FLAG_NO_PERSONALIZED_LEARNING', host)
        self.assertIn('PopupProperties(focusable = true, securePolicy = SecureFlagPolicy.SecureOn)', screen)
        self.assertIn('View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS', host)
        self.assertIn('View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS', host)
        self.assertNotIn('rememberSaveable(', screen)
        self.assertNotIn('KeyboardType.Password', screen)
        self.assertIn('if (busy || documentPending) return', activity)
        self.assertIn('check(!revoked && LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted)', activity)

    def test_manifest_and_share_boundaries(self):
        app = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot().find('application')
        activities = {x.get(ANDROID + 'name'): x for x in app.findall('activity')}
        manager = activities['.uix.collections.SequenceManagerActivity']
        share = activities['.uix.collections.SequenceShareActivity']
        for entry in (manager, share):
            self.assertEqual(entry.get(ANDROID + 'theme'), '@style/Theme.AppCompat.DayNight.NoActionBar')
        self.assertEqual(manager.get(ANDROID + 'exported'), 'false')
        self.assertEqual(manager.findall('intent-filter'), [])
        self.assertEqual(share.get(ANDROID + 'exported'), 'true')
        src = ACTIVITY.read_text()
        self.assertIn('intent.getCharSequenceExtra(Intent.EXTRA_TEXT)', src)
        self.assertIn('savedInstanceState != null || (!incomingShare && !consumePrivateLaunch())', src)
        self.assertIn('require(!incomingShare)', src)
        self.assertNotIn('Intent.EXTRA_STREAM', src)
        self.assertNotIn('takePersistableUriPermission', src)


if __name__ == '__main__':
    unittest.main()

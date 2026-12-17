"""Source wiring and configuration policy; JVM tests execute the actual request registry."""
import unittest
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'


class PrivateDocumentLifecycleTests(unittest.TestCase):
    def test_document_callbacks_consume_exact_request_before_dispatch(self):
        for path in ('collections/SequenceManagerActivity.kt', 'stickers/StickerImportActivity.kt',
                     'stickers/CollectionBackupActivity.kt'):
            s = (UIX / path).read_text()
            callback = s.split('override fun onActivityResult(', 1)[1].split('\n    }', 1)[0]
            self.assertIn('documents.take(requestCode)', callback)
            self.assertLess(callback.index('documents.take(requestCode)'), callback.index('resultCode != RESULT_OK'))
            self.assertIn('documents.begin(', s)
            self.assertIn('documents.revoke()', s)
            self.assertIn('savedInstanceState != null', s)
            self.assertIn('override fun onNewIntent(', s)
            self.assertNotIn('takePersistableUriPermission', s)

    def test_live_geometry_changes_and_private_configuration_revocation(self):
        android = '{http://schemas.android.com/apk/res/android}'
        activities = {x.get(android + 'name'): x for x in ET.parse(ROOT / 'java/AndroidManifest.xml').getroot().find('application').findall('activity')}
        for name in ('stickers.StickerImportActivity', 'stickers.StickerShareActivity', 'stickers.CollectionBackupActivity',
                     'stickers.StickerManagerActivity', 'collections.SequenceManagerActivity', 'collections.SequenceShareActivity'):
            flags = set(activities['.uix.' + name].get(android + 'configChanges').split('|'))
            self.assertTrue({'orientation', 'screenLayout', 'screenSize', 'smallestScreenSize', 'keyboardHidden', 'keyboard', 'density', 'fontScale'} <= flags)
        host = (UIX / 'collections/ui/CollectionUi.kt').read_text()
        self.assertIn('LocalSaveableStateRegistry provides null', host)
        callback = host.split('override fun onConfigurationChanged(', 1)[1].split('\n    }', 1)[0]
        self.assertLess(callback.index('onPrivateConfigurationInvalidated()'), callback.index('super.onConfigurationChanged'))

    def test_worker_and_child_guard_wiring(self):
        catalog = (UIX / 'stickers/StickerLibrary.kt').read_text().split('fun catalog(', 1)[1].split('fun importSticker(', 1)[0]
        self.assertEqual(catalog.count('check(authorized())'), 3)
        self.assertIn('StickerLibrary.catalog(context, ::sessionAuthorized)', (UIX / 'actions/StickerAction.kt').read_text())
        sequence = (UIX / 'actions/emoji/SequencePanel.kt').read_text()
        self.assertIn('childOpen.get() && sessionOpen()', sequence)
        self.assertIn('onDispose { childOpen.set(false); observer?.close() }', sequence)

    def test_remount_state_and_nonrepeatable_operation_guard(self):
        sticker = (UIX / 'actions/StickerAction.kt').read_text()
        holder = sticker.split('private class StickerSearchState', 1)[1].split('@OptIn', 1)[0]
        for token in ('val selected = mutableStateOf', 'val filter = mutableStateOf', 'val sort = mutableStateOf',
                      'var browseGrid by mutableStateOf', 'val detailGrid = mutableStateOf', 'mounts.close()'):
            self.assertIn(token, holder)
        self.assertIn('selected?.takeIf { data?.records?.contains(it) == true }', sticker)
        self.assertIn('if (data == null)', sticker)
        self.assertIn('val gridState = if (record == null) browseGridState else detailGridState', sticker)
        self.assertIn('} else key(record?.id) { LazyVerticalGrid', sticker)
        grid = sticker.split('} else key(record?.id) { LazyVerticalGrid', 1)[1].split('contentPadding =', 1)[0]
        self.assertIn('state = gridState', grid)
        self.assertIn('searchState.mounts.isCurrent(mount)', sticker)
        self.assertEqual(sticker.count('searchState.mounts.beginOperation(mount)'), 2)
        self.assertEqual(sticker.count('searchState.mounts.finishOperation(mount)'), 2)
        self.assertIn('searchState.mounts.detach(mount)', sticker)
        sequence = (UIX / 'actions/emoji/SequencePanel.kt').read_text()
        self.assertIn('var selection by browse.selection', sequence)
        self.assertIn('state = browse.grid', sequence)
        emoji = (UIX / 'actions/EmojiAction.kt').read_text()
        self.assertIn('val mounts = sequenceMounts', emoji)
        self.assertIn('mounts.isCurrent(mount)', emoji)
        self.assertIn('titleCurrent()', emoji)
        editor = (UIX / 'ActionTextEdit.kt').read_text()
        self.assertIn('setTextChangeCallback { if (!privateText || ownsOverride?.invoke() == true) text.value = it }', editor)
        self.assertIn('(!privateText || mayAcquirePrivateConnection?.invoke() != false)', editor)
        sequence_manager = (UIX / 'collections/SequenceManagerActivity.kt').read_text()
        self.assertEqual(sequence_manager.count('store.withAuthorization(::available) { action() }'), 2)

    def test_metadata_publication_and_backup_worker_revocation(self):
        storage = (UIX / 'collections/LocalCollections.kt').read_text()
        staged = storage.split('override fun replaceAuthorized(', 1)[1]
        self.assertLess(staged.index('stream.fd.sync()'), staged.index('checkUnlocked(); check(permitted())', staged.index('stream.fd.sync()')))
        self.assertLess(staged.index('checkUnlocked(); check(permitted())', staged.index('stream.fd.sync()')), staged.index('file.finishWrite(stream)'))
        self.assertIn('file.failWrite(stream)', staged)
        store = (UIX / 'collections/CollectionStore.kt').read_text()
        self.assertIn('finally { permit = previous }', store)
        self.assertIn('storage.replaceAuthorized(encoded, current)', store)
        self.assertIn('store.withAuthorization(authorized, action)', (UIX / 'stickers/StickerLibrary.kt').read_text())
        backup = (UIX / 'stickers/CollectionBackupActivity.kt').read_text()
        self.assertIn('activeWork?.cancel(true)', backup)
        self.assertIn('worker.execute { runCatching { cleanup() } }', backup)

    def test_provider_cancellation_and_staging_are_live_paths(self):
        for path, read, write in (('collections/SequenceManagerActivity.kt', 1, 1),
                                  ('stickers/StickerImportActivity.kt', 1, 0),
                                  ('stickers/CollectionBackupActivity.kt', 1, 1)):
            src = (UIX / path).read_text()
            self.assertEqual(src.count('documentIO.read(contentResolver,'), read)
            self.assertEqual(src.count('documentIO.write(contentResolver,'), write)
            for hook in ('private fun revoke()', 'override fun onDestroy()'):
                self.assertIn('documentIO.revoke()', src.split(hook, 1)[1].split('\n    }', 1)[0])
            self.assertNotIn('contentResolver.openInputStream(', src)
            self.assertNotIn('contentResolver.openOutputStream(', src)
        io = (UIX / 'collections/PrivateDocumentIO.kt').read_text()
        for mode in ('"r"', '"wt"'):
            self.assertIn(f'openAssetFileDescriptor(uri, {mode}, signal)', io)
        self.assertEqual(io.count('scope.use(signal::cancel'), 2)
        scope = (UIX / 'collections/PrivateTransferScope.kt').read_text()
        self.assertIn('if (!admit(transfer, resource))', scope)
        self.assertIn('dispatchCancellation { transfer.cancelOpen() }', scope)
        self.assertIn('dispatchCancellation { transfer.close(resource) }', scope)
        importer = (UIX / 'stickers/StickerImportActivity.kt').read_text()
        self.assertLess(importer.index('documentIO.read(contentResolver,'), importer.index('stageStickerSource(input, source, mayRead)'))
        self.assertLess(importer.index('stageStickerSource(input, source, mayRead)'), importer.index('source.inputStream().use'))
        self.assertIn('StickerLibrary.importSticker(this, input, type, mayRead, collection)', importer)
        stage = (UIX / 'stickers/StickerSourceStaging.kt').read_text()
        self.assertLess(stage.index('val count = input.read(buffer)'), stage.index('guard() // A read'))
        self.assertLess(stage.index('require(total <= StickerLimits.MAX_FILE_BYTES)'), stage.index('output.write(buffer, 0, count)'))

    def test_private_launch_recreation_and_actual_owner_guards(self):
        host = (UIX / 'collections/ui/CollectionUi.kt').read_text()
        self.assertIn('super.onCreate(null)', host)
        self.assertIn('outState.clear()', host)
        self.assertIn('outState.putBoolean("futox.private.recreated", true)', host)
        self.assertIn('super.onRestoreInstanceState(Bundle())', host)
        self.assertIn('admissions.consume(ticket, javaClass.name)', host)
        self.assertIn('intent = Intent()', host)
        for path in ('collections/SequenceManagerActivity.kt', 'stickers/StickerImportActivity.kt',
                     'stickers/CollectionBackupActivity.kt', 'stickers/StickerManagerActivity.kt'):
            src = (UIX / path).read_text()
            self.assertIn('!consumePrivateLaunch()', src)
            self.assertIn('PrivateCollectionActivity.launchPrivate(context, Intent(context,', src)
        emoji = (UIX / 'actions/EmojiAction.kt').read_text()
        self.assertIn('searchActive = { sequenceSearchEditing.value || sequenceSearchReleasing.value }', emoji)
        self.assertIn('interactionCurrent = { mounted() && interaction == sequenceSearchGeneration }', emoji)
        sequence = (UIX / 'actions/emoji/SequencePanel.kt').read_text()
        self.assertIn('interactionCurrent() && !searchActive()', sequence)
        self.assertIn('presentSequencePanel(store.library(), selection, currentQuery()).rows', sequence)
        sticker = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('selected != record || catalog?.records?.contains(record) != true', sticker)
        library = (UIX / 'stickers/StickerLibrary.kt').read_text()
        self.assertIn('store.withAuthorization(authorized) { it.forgetSticker(record.id) }', library)
        self.assertIn('repo.read(record, authorized)', library)
        provider = (UIX / 'stickers/StickerShareProvider.kt').read_text()
        self.assertIn('LocalStickers.get(app).read(record, authorized)', provider)


if __name__ == '__main__':
    unittest.main()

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


if __name__ == '__main__':
    unittest.main()

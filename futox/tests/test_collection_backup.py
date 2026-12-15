"""Production entry points, privacy boundaries and hosted/standalone test registration."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
STICKERS = UIX / 'stickers'
A = '{http://schemas.android.com/apk/res/android}'


class CollectionBackupIntegrationTests(unittest.TestCase):
    def test_private_user_selected_transfer(self):
        app = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot().find('application')
        activity = next(x for x in app.findall('activity') if x.get(A+'name') == '.uix.stickers.CollectionBackupActivity')
        self.assertEqual(activity.get(A+'exported'), 'false')
        self.assertEqual(activity.findall('intent-filter'), [])
        ui = (STICKERS / 'CollectionBackupActivity.kt').read_text()
        for guard in ('FLAG_SECURE', 'SequenceLockObserver', 'revoked.set(true)', 'Intent.ACTION_OPEN_DOCUMENT',
                      'Intent.ACTION_CREATE_DOCUMENT', 'uri.scheme != "content"', 'CollectionBackup.preflight',
                      'CollectionConfirmation(', 'resolvePrompt(current, true)', 'CollectionBackup.restore', 'BackupStaging.open(cacheDir)',
                      'CollectionBackupScreen(', 'store.withAuthorization(::authorized) { it.cleanDanglingEntries'):
            self.assertIn(guard, ui)
        self.assertIn('CollectionStatus(', (STICKERS/'CollectionBackupScreen.kt').read_text())
        shared_ui = (UIX/'collections/ui/CollectionUi.kt').read_text()
        self.assertIn('liveRegion = LiveRegionMode.Polite', shared_ui)
        self.assertIn('heightIn(min = 48.dp)', shared_ui)
        self.assertIn('SecureFlagPolicy.SecureOn', shared_ui)
        for forbidden in ('takePersistableUriPermission', 'grantUriPermission(', 'ACTION_SEND', 'deleteDocument(', 'deleteRecursively('):
            self.assertNotIn(forbidden, ui)
        sequence = (UIX/'collections/SequenceManagerActivity.kt').read_text()
        self.assertIn('allowBackup = !incomingShare', sequence)
        self.assertIn('require(!incomingShare)', sequence)
        self.assertIn('if (allowBackup) CollectionDropdownMenuItem', (UIX/'collections/ui/SequenceManagerScreen.kt').read_text())
        self.assertIn('CollectionBackupActivity.launch(this)', (STICKERS/'StickerManagerActivity.kt').read_text())
        self.assertLess(ui.index('output.flush(); raw.fd.sync()'), ui.index('documentIO.write(contentResolver, uri'))

    def test_bounded_versioned_codec_and_commit_order(self):
        source = (STICKERS / 'CollectionBackup.kt').read_text()
        for guard in ('stream.readInt() == MAGIC && stream.readInt() == VERSION', 'MAX_METADATA', 'MAX_LIBRARY_BYTES',
                      'MAX_FILE_BYTES', 'ids.add(id)', 'MessageDigest.isEqual', 'stream.read() == -1', 'validate(library, ids)',
                      'recents = emptyList()', 'synchronized(repo)', 'synchronized(store)', 'repo.preflightRestore',
                      'repo.list() == expected', 'store.commitBackupMerge(before, after, authorized)'):
            self.assertIn(guard, source)
        self.assertLess(source.index('preflight(snapshot, repo, store, authorized)', source.index('fun restore(')),
                        source.index('repo.importSticker', source.index('fun restore(')))
        self.assertNotIn('ZipInputStream', source)
        self.assertNotIn('ObjectInputStream', source)
        self.assertIn('"media-$index"', source)
        staging = (STICKERS/'BackupStaging.kt').read_text()
        for guard in ('sessionName.matches', 'file.absoluteFile == file.canonicalFile', 'it !in active', 'members.all', 'memberName.matches'):
            self.assertIn(guard, staging)
        self.assertNotIn('deleteRecursively', staging)

    def test_locale_roster_and_format_arguments(self):
        res = ROOT/'java/res'
        files = sorted(res.glob('values*/strings-futox-backup.xml'))
        self.assertEqual({p.parent for p in files}, {p.parent for p in res.glob('values*/strings-futox-static.xml')})
        self.assertEqual(len(files), 92)
        def rows(path):
            return {x.get('name'): ''.join(x.itertext()).strip() for x in ET.parse(path).getroot().findall('string')}
        expected = rows(res/'values/strings-futox-backup.xml')
        for path in files:
            actual = rows(path)
            self.assertEqual(actual.keys(), expected.keys(), str(path))
            for key, text in actual.items():
                self.assertTrue(text, str(path))
                self.assertEqual(sorted(re.findall(r'%\d+\$[ds]', text)), sorted(re.findall(r'%\d+\$[ds]', expected[key])), str(path))

    def test_bokmal_backup_strings_are_consistent(self):
        res = ROOT/'java/res'
        base = res/'values/strings-futox-backup.xml'
        generic = res/'values-nb/strings-futox-backup.xml'
        regional = res/'values-nb-rNO/strings-futox-backup.xml'
        self.assertEqual(generic.read_bytes(), regional.read_bytes())
        english = {x.get('name'): x.text for x in ET.parse(base).getroot().findall('string')}
        for entry in ET.parse(generic).getroot().findall('string'):
            name = entry.get('name')
            self.assertNotEqual(entry.text, english[name], name)
            self.assertNotRegex(entry.text, r'\\bmedia\\b', name)
        self.assertNotIn('English fallback', generic.read_text())

    def test_optimized_catalog_and_behavior_registration(self):
        panel = (UIX/'actions/StickerAction.kt').read_text()
        self.assertIn('remember(data, filter, collection, term, sort)', panel)
        self.assertIn('TextOverflow.Ellipsis', panel)
        self.assertIn('detail?.label.orEmpty().ifBlank { stickerDescription(item) }', panel)
        self.assertIn('if (needle.isEmpty()) rows else', (STICKERS/'StickerCatalog.kt').read_text())
        checks = (ROOT/'src/test/java/org/futo/inputmethod/latin/uix/stickers/CollectionBackupChecks.kt').read_text()
        wrapper = (ROOT/'src/test/java/org/futo/inputmethod/latin/uix/stickers/CollectionBackupTest.kt').read_text()
        main = (ROOT/'futox/tests/kotlin/CollectionBackupChecksMain.kt').read_text()
        for name in ('roundTripOriginalsAndHistory', 'corruptionVersionAndBounds', 'conflictAndCapacityPreflight',
                     'metadataFailureRetryAndRevocation', 'cleanupAndStagingOwnership'):
            self.assertIn('fun '+name+'(', checks)
            self.assertIn('@Test fun '+name+'(', wrapper)
            self.assertIn('::'+name, main)


if __name__ == '__main__':
    unittest.main()

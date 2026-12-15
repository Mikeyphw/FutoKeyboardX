"""OUI07 source wiring: backup presentation, explicit review, and private staging lifetime."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
STICKERS = ROOT / 'java/src/org/futo/inputmethod/latin/uix/stickers'
ACTIVITY = (STICKERS / 'CollectionBackupActivity.kt').read_text()
SCREEN = (STICKERS / 'CollectionBackupScreen.kt').read_text()


class BackupUiChecks(unittest.TestCase):
    def test_confirm_export_before_picker(self):
        prompt = ACTIVITY[ACTIVITY.index('private fun confirmExport'):ACTIVITY.index('private fun confirmCleanup')]
        self.assertIn('Prompt(getString(R.string.futox_backup_warning)', prompt)
        self.assertIn('{ choose(EXPORT) }', prompt)
        self.assertIn('if (!idle()) return', prompt)
        self.assertEqual(ACTIVITY.count('choose(EXPORT)'), 1)

    def test_review_single_use_and_stale_state(self):
        restore = ACTIVITY[ACTIVITY.index('private fun resolveReview'):]
        self.assertIn('review !== expected', restore)
        self.assertLess(restore.index('review = null'), restore.index('CollectionBackup.restore('))
        self.assertLess(restore.index('reviewedInventory).matches('), restore.index('CollectionBackup.restore('))
        self.assertIn('synchronized(store)', restore)
        self.assertIn('finally { cleanup() }', restore)
        self.assertIn('onReview(review, true)', SCREEN)
        self.assertIn('onReview(review, false)', SCREEN)
        self.assertEqual(ACTIVITY.count('documentIO.read(contentResolver,'), 1)

    def test_revocation_and_cleanup(self):
        self.assertIn('SequenceLockObserver(this) { revoke() }', ACTIVITY)
        self.assertIn('revoked.compareAndSet(false, true)', ACTIVITY)
        self.assertIn('activeWork?.cancel(true)', ACTIVITY)
        self.assertIn('clearUi(); revokeCollectionContent(); finish()', ACTIVITY)
        self.assertIn('snapshot = null; reviewedInventory = null', ACTIVITY)
        self.assertIn('worker.execute { runCatching { cleanup() } }', ACTIVITY)
        self.assertIn('worker.shutdown()', ACTIVITY)
        self.assertNotIn('takePersistableUriPermission', ACTIVITY)
        self.assertNotIn('rememberSaveable', SCREEN)

    def test_real_progress_and_uncertain_provider_result(self):
        self.assertLess(ACTIVITY.index('raw.fd.sync()'), ACTIVITY.index('documentIO.write(contentResolver, uri'))
        self.assertLess(ACTIVITY.index('output.write(buffer, 0, count)'), ACTIVITY.index('written += count'))
        self.assertIn('check(written == total); output.flush()', ACTIVITY)
        self.assertIn('futox_backup_export_uncertain', ACTIVITY)
        self.assertIn('futox_backup_restore_uncertain', ACTIVITY)
        self.assertIn('transfer.fraction', SCREEN)
        self.assertNotIn('deleteDocument(', ACTIVITY)

    def test_storage_overview_limits_and_accessibility(self):
        for marker in ('StickerLimits.MAX_LIBRARY_BYTES', 'StickerLimits.MAX_ITEMS', 'summary.danglingEntries',
                       'summary.danglingDetails', 'summary.danglingRecents', 'liveRegion = LiveRegionMode.Polite',
                       'CollectionHeading(label)', 'Formatter.formatShortFileSize', 'CollectionBody(Modifier.weight(1f))'):
            self.assertIn(marker, SCREEN)
        visuals = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/collections/ui/CollectionVisuals.kt').read_text()
        self.assertIn('modifier.semantics { heading() }', visuals)
        self.assertIn('store.withAuthorization(::authorized) { it.cleanDanglingEntries(', ACTIVITY)
        self.assertIn('BackupStaging.open(cacheDir).use { guard() }', ACTIVITY)

    def test_locale_coverage(self):
        res = ROOT / 'java/res'
        base = res / 'values/strings-futox-oui07.xml'
        keys = {entry.get('name') for entry in ET.parse(base).getroot()}
        files = list(res.glob('values*/strings-futox-oui07.xml'))
        self.assertEqual(len(files), 92)
        self.assertEqual({p.parent for p in files}, {p.parent for p in res.glob('values*/strings-futox-oui06.xml')})
        for file in files:
            self.assertEqual({entry.get('name') for entry in ET.parse(file).getroot()}, keys)


if __name__ == '__main__':
    unittest.main()

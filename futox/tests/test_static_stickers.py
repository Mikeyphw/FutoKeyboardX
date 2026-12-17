"""Production wiring checks; JVM tests cover the underlying data and capability behavior."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
A = '{http://schemas.android.com/apk/res/android}'


class StaticStickerIntegrationTests(unittest.TestCase):
    def test_provider_and_share_boundaries(self):
        app = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot().find('application')
        provider = next(x for x in app.findall('provider') if x.get(A+'name') == '.uix.stickers.StickerShareProvider')
        self.assertEqual(provider.get(A+'authorities'), '${applicationId}.futox.stickers')
        self.assertEqual(provider.get(A+'exported'), 'false')
        self.assertEqual(provider.get(A+'grantUriPermissions'), 'true')
        share = next(x for x in app.findall('activity') if x.get(A+'name') == '.uix.stickers.StickerShareActivity')
        self.assertEqual(share.get(A+'exported'), 'true')
        self.assertEqual({x.get(A+'name') for x in share.findall('intent-filter/action')}, {'android.intent.action.SEND', 'android.intent.action.SEND_MULTIPLE'})
        manager = next(x for x in app.findall('activity') if x.get(A+'name') == '.uix.stickers.StickerManagerActivity')
        self.assertEqual(manager.get(A+'exported'), 'false')
        src = (UIX/'stickers/StickerShareProvider.kt').read_text()
        for guard in ['checkUriPermission', 'Binder.getCallingUid()', 'callingPackage', 'uri.encodedPath', 'MODE_READ_ONLY', 'leases.clear()', 'LocalStickers.get(app).read(lease.record, { runCatching { requireLease(uri) == lease }.getOrDefault(false) })']:
            self.assertIn(guard, src)
        self.assertNotIn('grantUriPermission(', src)

    def test_explicit_send_no_native_fallback(self):
        panel = (UIX/'actions/StickerAction.kt').read_text()
        self.assertEqual(panel.count('manager.deliverSticker('), 1)
        for guard in ['target.accepts(', 'manager.isStickerTargetCurrent(target)', 'StickerShareProvider.prepare(', 'StickerShareProvider.revoke(', 'target.recordRecent', 'it.recordRecent', 'privateText = true', 'onClick = { send(record) }']:
            self.assertIn(guard, panel)
        self.assertEqual(panel.count('manager.deliverNativeSticker('), 1)
        self.assertIn('if (native) manager.deliverNativeSticker', panel)
        self.assertIn('onClick = { send(record, native = true) }', panel)
        delivery = (UIX/'stickers/StickerDelivery.kt').read_text()
        self.assertEqual(delivery.count('.commitContent('), 1)
        self.assertIn('INPUT_CONTENT_GRANT_READ_URI_PERMISSION', delivery)
        self.assertIn('this.epoch == epoch && this.editor === editor && this.connection === connection', delivery)
        self.assertIn('matchesBase(latest.editor, latest.connection, latest.epoch)', delivery)
        self.assertIn('TYPE_TEXT_VARIATION_PASSWORD', delivery)
        manager = (UIX/'UixManager.kt').read_text()
        self.assertIn('latinIME.sequenceEditorEpoch, latinIME)', manager)
        self.assertIn('latinIME.isInputConnectionOverridden) return null', manager)

    def test_batch_confirmation_and_pack_routes(self):
        importer = (UIX/'stickers/StickerImportActivity.kt').read_text()
        for guard in ['MAX_BATCH = 16', 'EXTRA_ALLOW_MULTIPLE', 'ACTION_SEND_MULTIPLE', 'sources.distinct()', 'checkUriPermission(', 'onConfirm = ::startImport', 'FLAG_SECURE', 'StickerLibrary.importSticker', 'prepareReview(incoming)', 'collection)']:
            self.assertIn(guard, importer)
        self.assertNotIn('takePersistableUriPermission', importer)
        batch = (UIX/'stickers/StickerImportBatch.kt').read_text()
        self.assertIn('unconfirmed = progress.unconfirmed + 1', batch)
        self.assertIn('if (!shouldContinue()) break', batch)
        manager = (UIX/'stickers/StickerManagerActivity.kt').read_text()
        for route in ['it.create(name)', 'it.rename(', 'it.delete(', 'it.reorder(', 'it.reorderEntry(', 'it.assignSticker(', 'it.createCollectionForSticker(', 'it.labelSticker(', 'it.tagSticker(', 'it.favoriteSticker(', 'it.clearStickerRecents()', 'StickerLibrary.delete', 'FLAG_SECURE']:
            self.assertIn(route, manager)

    def test_hf02_android_unit_test_classpath_and_fidelity(self):
        checks = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/StickerStaticChecks.kt').read_text()
        self.assertNotRegex(checks, r'(?m)^import\s+(?:javax\.imageio|java\.awt)\.')
        self.assertIn('import java.util.zip.InflaterInputStream', checks)
        self.assertIn('checkTransparentPngFixture(original)', checks)
        self.assertIn('original.contentEquals(bytes)', checks)
        self.assertIn('row[i + 3] == (if (transparent) 0 else 128)', checks)
        self.assertIn('original[24].toInt() and 0x10', checks)
        wrapper = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/StickerStaticTest.kt').read_text()
        self.assertIn('@Test fun transparentOriginalFidelity() = StickerStaticChecks().transparentOriginalFidelity()', wrapper)

    def test_static_locale_roster(self):
        resources = ROOT / 'java/res'
        expected = {p.parent for p in resources.glob('values*/strings-futox-stickers.xml')}
        files = sorted(resources.glob('values*/strings-futox-static.xml'))
        self.assertEqual({p.parent for p in files}, expected)
        self.assertEqual(len(files), 92)
        def rows(p):
            return {x.get('name'): ''.join(x.itertext()).strip() for x in ET.parse(p).getroot().findall('string')}
        default = rows(resources / 'values/strings-futox-static.xml')
        self.assertEqual(len(default), 10)
        for file in files:
            current = rows(file)
            self.assertEqual(current.keys(), default.keys(), str(file))
            self.assertTrue(all(current.values()), str(file))

    def test_static_pack_import_preserves_originals(self):
        library = (UIX/'stickers/StickerLibrary.kt').read_text()
        self.assertLess(library.index('require(scoped.snapshot().any { it.id == collection })'), library.index('repo.importSticker(input, mime, authorized)'))
        self.assertIn('imported.record.id', library)
        self.assertIn('scoped.add(collection,', library)
        self.assertNotIn('compress(', library)
        self.assertNotIn('delete(record', library[library.index('fun importSticker'):library.index('fun delete')])


if __name__ == '__main__':
    unittest.main()

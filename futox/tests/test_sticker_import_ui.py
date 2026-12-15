"""OUI06 source wiring; actual rendering and external-provider acceptance require Android CI/device tests."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
STICKERS = ROOT / 'java/src/org/futo/inputmethod/latin/uix/stickers'
ACTIVITY = STICKERS / 'StickerImportActivity.kt'
SCREEN = STICKERS / 'StickerImportScreen.kt'
BATCH = STICKERS / 'StickerImportBatch.kt'


class StickerImportUiTests(unittest.TestCase):
    def test_explicit_consent_and_one_shot_dispatch(self):
        src = ACTIVITY.read_text()
        self.assertIn('onConfirm = ::startImport', src)
        self.assertIn('if (!available() || screen !== expected || expected.mustChoose) return', src)
        start = src[src.index('private fun startImport'):src.index('private fun requestStop')]
        self.assertLess(start.index('sources = emptyList()'), start.index('screen = StickerImportScreenState.Running('))
        self.assertLess(start.index('screen = StickerImportScreenState.Running('), start.index('io.execute {'))
        self.assertEqual(src.count('documentIO.read(contentResolver,'), 1)
        self.assertEqual(src.count('contentResolver.getType('), 1)
        for token in ('documentIO.read(contentResolver,', 'contentResolver.getType(', 'StickerLibrary.importSticker('):
            self.assertIn(token, start)
        self.assertIn('if (externalShare) require(hasReadGrant(uri))', start)
        self.assertLess(start.index('require(hasReadGrant(uri))'), start.index('contentResolver.getType('))
        self.assertLess(start.rindex('require(hasReadGrant(uri))'), start.index('documentIO.read(contentResolver,'))
        self.assertIn('require(incoming.all(::hasReadGrant))', src)
        self.assertIn('Intent.FLAG_GRANT_READ_URI_PERMISSION', src)
        self.assertNotIn('takePersistableUriPermission', src)
        self.assertNotIn('contentResolver.query(', src)

    def test_share_saf_validation_and_replay_refusal(self):
        src = ACTIVITY.read_text()
        for token in ('MAX_BATCH = 16', 'Intent.ACTION_OPEN_DOCUMENT', 'Intent.EXTRA_ALLOW_MULTIPLE',
                      'Intent.EXTRA_MIME_TYPES', 'Intent.ACTION_SEND_MULTIPLE', 'data.data == null',
                      'sources.distinct().size == sources.size', 'uri.scheme == "content"',
                      'extras.isEmpty() || clip.isEmpty() || extras == clip', 'result.size == 1',
                      'clip.size == 1 && clip.single() == uri', 'savedInstanceState != null',
                      'screen !is StickerImportScreenState.Picking || externalShare'):
            self.assertIn(token, src)
        self.assertIn('override fun onNewIntent(intent: Intent)', src)
        self.assertIn('if (!available() || externalShare || screen !is StickerImportScreenState.Choose) return', src)
        self.assertIn('if (resultCode != RESULT_OK) { screen = StickerImportScreenState.Choose; return }', src)

    def test_material_review_destination_and_accessibility(self):
        src = SCREEN.read_text()
        for token in ('CollectionScreen(', 'CollectionBody(', 'LazyColumn(', 'OutlinedCard(',
                      'RadioButton(', 'PrivateCollectionInput {', 'OutlinedTextField(', 'Modifier.imePadding()',
                      'selectableGroup()', 'Role.RadioButton', 'LinearProgressIndicator(', 'LiveRegionMode.Polite',
                      'review.packs.filter', 'Box(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(12.dp))', 'item(key = "review-actions")', 'enabled = !review.mustChoose', 'onConfirm(state)', 'onDestination(state, it)'):
            self.assertIn(token, src)
        for token in ('BoxWithConstraints(', 'AlertDialog.Builder', 'rememberSaveable(', 'android.net.Uri', 'contentResolver', 'BitmapFactory'):
            self.assertNotIn(token, src)
        self.assertIn('StickerImportScreenState.Review.create(count, packs, requested)', ACTIVITY.read_text())
        self.assertIn('return copy(destination = id, mustChoose = false)', BATCH.read_text())

    def test_privacy_revocation_and_worker_lifecycle(self):
        src = ACTIVITY.read_text()
        self.assertLess(src.index('FLAG_SECURE'), src.index('setCollectionContent {'))
        self.assertLess(src.index('SequenceLockObserver(this) { revoke() }'), src.index('setCollectionContent {'))
        self.assertIn('io.shutdownNow(); clearPrivateState(); revokeCollectionContent(); finish()', src)
        self.assertIn('sources = emptyList(); selectedPack = null; screen = StickerImportScreenState.Choose', src)
        self.assertIn('LocalCollections.unlocked(this) && !Thread.currentThread().isInterrupted', src)
        self.assertIn('BackHandler { navigateBack() }', src)
        self.assertIn('if (screen is StickerImportScreenState.Running) requestStop() else revoke()', src)
        self.assertIn('shouldContinue = { authorized() && !stopAfterCurrent.get() }', src)
        self.assertIn('stopAfterCurrent.set(true)', src)
        self.assertIn('running.copy(progress = progress)', src)
        self.assertIn('if (!available()) { revoke(); return@runOnUiThread }', src)
        self.assertNotIn('AlertDialog.Builder', src)

    def test_resource_roster_and_format_arguments(self):
        res = ROOT / 'java/res'
        files = sorted(res.glob('values*/strings-futox-oui06.xml'))
        self.assertEqual({p.parent for p in files}, {p.parent for p in res.glob('values*/strings-futox-oui05.xml')})
        self.assertEqual(len(files), 92)
        def rows(p):
            return {x.get('name'): ''.join(x.itertext()).strip() for x in ET.parse(p).getroot().findall('string')}
        default = rows(res / 'values/strings-futox-oui06.xml')
        refs = set(re.findall(r'R\.string\.(futox_import_\w+)', SCREEN.read_text()))
        self.assertEqual(refs, set(default))
        for f in files:
            current = rows(f)
            self.assertEqual(current.keys(), default.keys(), str(f))
            self.assertTrue(all(current.values()), str(f))
            for key in default:
                self.assertEqual(re.findall(r'%\d+\$[ds]', current[key]), re.findall(r'%\d+\$[ds]', default[key]))


if __name__ == '__main__':
    unittest.main()

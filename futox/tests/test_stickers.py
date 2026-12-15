"""Exact integration and compatibility regressions; behavior has separate JVM/hosted gates."""
import re
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
JAVA = ROOT / 'java/src/org/futo/inputmethod/latin'
UIX = JAVA / 'uix'
ANDROID = '{http://schemas.android.com/apk/res/android}'


class StickerIntegrationTests(unittest.TestCase):
    def test_hf01_api_level_and_privacy_guards(self):
        self.assertRegex((ROOT / 'build.gradle').read_text(), r'\bminSdk\s+24\b')
        ime = (JAVA / 'LatinIME.kt').read_text()
        self.assertIn('sequenceEpochState = mutableLongStateOf(0L)', ime)
        self.assertNotIn('sequenceEpochState.value', ime)
        editor = (UIX / 'ActionTextEdit.kt').read_text()
        self.assertIn('autocorrect && !privateText', editor)
        self.assertRegex(editor, r'if \(Build.VERSION.SDK_INT >= 26\) \{\s+imeOptions = imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING')
        activity = (UIX / 'collections/SequenceManagerActivity.kt').read_text()
        host = (UIX / 'collections/ui/CollectionUi.kt').read_text()
        self.assertRegex(host, r'if \(Build.VERSION.SDK_INT >= 26\) \{\s+outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING')
        self.assertIn('SequencePromptContent(current', activity)
        self.assertIn('PrivateCollectionInput {', (UIX / 'collections/ui/SequenceDialogs.kt').read_text())
        target = (UIX / 'collections/SequenceTarget.kt').read_text()
        self.assertRegex(target, r'if \(Build.VERSION.SDK_INT >= 26\)\s+editor.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0 else false')
        delivery = (UIX / 'stickers/StickerDelivery.kt').read_text()
        self.assertIn('if (Build.VERSION.SDK_INT >= 25) editor.contentMimeTypes?.toList().orEmpty() else emptyList()', delivery)
        self.assertLess(delivery.index('Build.VERSION.SDK_INT < 25'), delivery.index('val advertised = target.editor.contentMimeTypes'))
        self.assertNotIn('SuppressLint', f'{editor}\n{activity}\n{target}\n{delivery}')

    def test_hf02_directory_sync_close_on_exec_api_boundary(self):
        local = (UIX / 'stickers/LocalStickers.kt').read_text()
        self.assertRegex(local, r'val closeOnExec = if \(Build.VERSION.SDK_INT >= 27\) OsConstants.O_CLOEXEC else 0x80000')
        self.assertEqual(local.count('OsConstants.O_CLOEXEC'), 1)
        self.assertIn('Os.open(directory.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or closeOnExec, 0)', local)
        self.assertRegex(local, r'try \{\s+check\(OsConstants.S_ISDIR\(Os.fstat\(fd\).st_mode\)\)\s+Os.fsync\(fd\)\s+\} finally \{ Os.close\(fd\) \}')
        self.assertNotIn('SuppressLint', local)
        self.assertNotIn('Os.fcntlInt', local)

    def test_registered_private_browse_and_import_route(self):
        registry = (UIX / 'actions/Registry.kt').read_text()
        entries = re.findall(r'"([^"]+)" to \w+Action,', registry.split('val ActionToId', 1)[0])
        self.assertEqual(entries[-2:], ['font_typer', 'stickers'])
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('LazyVerticalGrid', panel)
        self.assertIn('StickerImportActivity.launch(context, collection)', panel)
        self.assertIn('manager.requestDialog', panel)
        self.assertIn('StickerLibrary.delete(context, record, ::sessionAuthorized)', panel)
        self.assertIn('SequenceLockObserver(context)', panel)
        self.assertIn('restoration.clear(); sessionOpen.set(false)', panel)
        self.assertIn('searchState.mounts.detach(mount)', panel)
        self.assertIn('withContext(Dispatchers.IO)', panel)
        # O07 adds a separate explicit native route, never generic or raw sends.
        for forbidden in ('typeUri(', 'commitContent(', 'grantUriPermission('):
            self.assertNotIn(forbidden, panel)
        self.assertEqual(panel.count('manager.deliverNativeSticker('), 1)
        self.assertIn('onClick = { send(record, native = true) }', panel)
        manifest = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot()
        activity = next(a for a in manifest.findall('application/activity') if a.get(ANDROID + 'name') == '.uix.stickers.StickerImportActivity')
        self.assertEqual(activity.get(ANDROID + 'exported'), 'false')
        self.assertEqual(activity.findall('intent-filter'), [])
        importer = (UIX / 'stickers/StickerImportActivity.kt').read_text()
        self.assertIn('Intent.ACTION_OPEN_DOCUMENT', importer)
        self.assertIn('uri.scheme == "content"', importer)
        self.assertIn('contentResolver.openInputStream(uri)', importer)
        self.assertIn('importSticker(this, input, type, ::authorized, collection)', importer)
        self.assertIn('FLAG_SECURE', importer)
        self.assertNotIn('takePersistableUriPermission', importer)
        local = (UIX / 'stickers/LocalStickers.kt').read_text()
        self.assertIn('app.noBackupFilesDir', local)
        self.assertIn('!app.isDeviceProtectedStorage', local)
        self.assertIn('Os.fsync(fd)', local)
        self.assertIn('inJustDecodeBounds = true', local)
        self.assertIn('if (Build.VERSION.SDK_INT >= 28)', local)
        self.assertIn('decoded.allocationByteCount > edge.toLong() * edge * 4', local)
        self.assertIn('StickerLimits.PREVIEW_EDGE', panel)
        self.assertIn('StickerLimits.THUMBNAIL_EDGE', panel)

    def test_locale_roster(self):
        res = ROOT / 'java/res'
        files = sorted(res.glob('values*/strings-futox-stickers.xml'))
        expected = sorted(p.parent for p in res.glob('values*/strings-futox-sequences.xml'))
        self.assertEqual([p.parent for p in files], expected)
        self.assertEqual(len(files), 92)
        for file in files:
            items = ET.parse(file).getroot().findall('string')
            self.assertEqual([x.get('name') for x in items], ['futox_sticker_title'], str(file))
            self.assertTrue(''.join(items[0].itertext()).strip(), str(file))

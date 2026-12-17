"""HF08 source integration guards; hosted lint and Android execution remain required."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'

class Hf08LintRegressionTests(unittest.TestCase):
    def test_unboxed_generation(self):
        source = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('val generation = mutableLongStateOf(0L)', source)
        self.assertIn('generation.longValue++', source)
        self.assertNotIn('generation.value++', source)
        self.assertIn('var searchGeneration by searchState.generation', source)

    def test_focus_extension_and_child_target(self):
        source = (UIX / 'collections/ui/CollectionRestoration.kt').read_text()
        self.assertIn('internal fun Modifier.collectionRecordFocus(', source)
        self.assertIn('return this.focusRequester(requester)', source)
        self.assertIn('state.consume(request)', source)
        for path in ('collections/ui/SequenceManagerScreen.kt', 'stickers/StickerManagerScreen.kt'):
            screen = (UIX / path).read_text()
            self.assertNotIn('focus: Modifier', screen)
            self.assertIn('val focus = Modifier.collectionRecordFocus(restoration, ready, record.id, enabled, authorized)', screen)
            self.assertIn('then(focus).semantics { traversalIndex = 0f; testTag = "FutoxRecordPrimary"; testTagsAsResourceId = true }.collectionControlState(enabled).combinedClickable', screen)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('Modifier.collectionRecordFocus(restoration, ready, item.id, enabled, ::canRestore, requireWindowFocus = false)', panel)

    def test_viewport_preserves_full_size(self):
        source = (UIX / 'collections/ui/CollectionViewport.kt').read_text()
        self.assertIn('modifier: Modifier = Modifier,', source)
        self.assertIn('BoxWithConstraints(modifier.fillMaxSize())', source)

    def test_process_observer_admission_and_rollback(self):
        source = (UIX / 'stickers/LocalStickers.kt').read_text()
        self.assertNotIn('private var lockObserver:', source)
        body = source.split('@Synchronized private fun installPreviewObservers', 1)[1].split('@Synchronized fun get', 1)[0]
        self.assertLess(body.index('if (previewObserversInstalled) return'), body.index('SequenceLockObserver(app)'))
        self.assertLess(body.index('app.registerComponentCallbacks'), body.index('previewObserversInstalled = true'))
        self.assertIn('observer.close()', body)
        self.assertIn('throw failure', body)
        self.assertIn('SequenceLockObserver(app) { previews.clear(); playbackRequests.stopAll() }', body)
        self.assertIn('val app = context.applicationContext', source)

    def test_turkish_warning_and_review_container(self):
        strings = ET.parse(ROOT / 'java/res/values-tr/strings-futox-oui05.xml').getroot()
        warning = strings.find("string[@name='futox_sticker_batch_delete_confirm']").text
        self.assertIn('Her çıkartma ayrı olarak silinir ve işlem geri alınamaz.', warning)
        self.assertIn('kalıcı olarak silinsin mi?', warning)
        self.assertEqual(warning.count('%1$d'), 1)
        source = (UIX / 'stickers/StickerImportScreen.kt').read_text()
        self.assertNotIn('BoxWithConstraints', source)
        self.assertIn('Box(Modifier.widthIn(max = 680.dp).fillMaxSize().padding(12.dp))', source)
        self.assertIn('item(key = "review-actions") { ReviewActions(review, onConfirm, onCancel) }', source)

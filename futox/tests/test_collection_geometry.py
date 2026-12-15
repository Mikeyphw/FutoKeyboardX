"""Source integration assertions; geometry behavior is separately exercised on the JVM."""
import unittest
from pathlib import Path

UIX = Path(__file__).resolve().parents[2] / 'java/src/org/futo/inputmethod/latin/uix'


class GeometryIntegrationTests(unittest.TestCase):
    def test_viewports_use_constraints(self):
        viewport = (UIX / 'collections/ui/CollectionViewport.kt').read_text()
        self.assertIn('CollectionGeometry(maxWidth.value, maxHeight.value, LocalDensity.current.fontScale)', viewport)
        for path, base in [('actions/StickerAction.kt', 104), ('actions/emoji/SequencePanel.kt', 160),
                           ('stickers/StickerManagerScreen.kt', 148)]:
            source = (UIX / path).read_text()
            self.assertIn('CollectionViewport', source)
            self.assertIn(f'GridCells.Adaptive(geometry.gridCell({base}f).dp)', source)
            self.assertIn('Arrangement.spacedBy(geometry.spacing.dp)', source)

    def test_private_editor_reuses_view_and_updates_native_metrics(self):
        editor = (UIX / 'ActionTextEdit.kt').read_text()
        self.assertIn('val editText = remember {', editor)
        self.assertIn('factory = { editText }', editor)
        self.assertIn('view.paint.fontMetricsInt', editor)
        self.assertIn('view.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSizeToUse)', editor)
        self.assertIn('if (view.minimumHeight != minimum)', editor)
        for path in ('actions/StickerAction.kt', 'actions/EmojiAction.kt'):
            source = (UIX / path).read_text()
            self.assertIn('heightIn(max = geometry.searchLimit.dp).verticalScroll', source)
            self.assertIn('16.sp.toDp()', source)
            self.assertIn('privateText = true', source)
        self.assertNotIn('heightIn(min = 36.dp, max = 48.dp)', (UIX / 'actions/StickerAction.kt').read_text())

    def test_actions_and_image_bounds(self):
        manager = (UIX / 'stickers/StickerManagerScreen.kt').read_text()
        self.assertLess(manager.index('LazyVerticalGrid('), manager.index('item(key = "batch-actions"'))
        self.assertIn('FlowRow(', manager)
        self.assertIn('size(minOf(maxWidth, previewLimit))', manager)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('size(minOf(maxWidth, previewHeight))', panel)
        self.assertIn('previewHeight = geometry.previewEdge(220f).dp', panel)
        self.assertIn('size(geometry.previewEdge(360f).dp)', (UIX / 'stickers/StickerDetailsScreen.kt').read_text())
        self.assertIn('heightIn(max = geometry.headingLimit.dp)', (UIX / 'collections/ui/CollectionUi.kt').read_text())

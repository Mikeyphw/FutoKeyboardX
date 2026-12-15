"""Regression guard for Compose DSL receiver isolation in manager search rows."""
import unittest
from pathlib import Path

UIX = Path(__file__).resolve().parents[2] / 'java/src/org/futo/inputmethod/latin/uix'


class ManagerSearchReceiverScopeTests(unittest.TestCase):
    def check_search(self, path, next_item):
        source = (UIX / path).read_text()
        start = source.index('item(key = "search"')
        stop = source.index('item(key = "' + next_item + '"', start)
        block = source[start:stop]
        capture = 'val searchFieldWidth = geometry.searchFieldWidth(maxWidth.value).dp'
        self.assertEqual(block.count(capture), 1)
        outer = block.index('BoxWithConstraints(')
        nested = block.index('FlowRow(')
        self.assertLess(outer, block.index(capture))
        self.assertLess(block.index(capture), nested)
        self.assertIn('Modifier.width(searchFieldWidth)', block[nested:])
        self.assertNotIn('maxWidth', block[nested:])

    def test_sequence_manager_search(self):
        self.check_search('collections/ui/SequenceManagerScreen.kt', 'filters')

    def test_sticker_manager_search(self):
        self.check_search('stickers/StickerManagerScreen.kt', 'import')

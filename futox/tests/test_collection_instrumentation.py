import sys
import tempfile
import unittest
from pathlib import Path
from xml.etree.ElementTree import Element, SubElement, ElementTree

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'futox/sync'))
from collection_instrumentation import CLASS, EXPECTED, verify


class CollectionInstrumentationTests(unittest.TestCase):
    def report(self, directory, names, outcome=None):
        suite = Element('testsuite')
        for name in names:
            node = SubElement(suite, 'testcase', classname=CLASS, name=name)
            if outcome:
                SubElement(node, outcome)
        ElementTree(suite).write(directory / 'results.xml')

    def test_exact_roster(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory)
            self.report(path, EXPECTED)
            self.assertEqual(verify(path), EXPECTED)

    def test_missing_duplicate_failed_and_skipped_are_rejected(self):
        for names, outcome in [(list(EXPECTED)[:1], None), (list(EXPECTED)*2, None),
                               (EXPECTED, 'failure'), (EXPECTED, 'error'), (EXPECTED, 'skipped')]:
            with self.subTest(names=names, outcome=outcome), tempfile.TemporaryDirectory() as directory:
                path = Path(directory)
                self.report(path, names, outcome)
                with self.assertRaises(ValueError):
                    verify(path)

    def test_required_gate_and_focus_observation(self):
        workflow = (ROOT / '.github/workflows/futox-ci.yml').read_text()
        self.assertIn('needs: [source, android, warm, collection-instrumentation]', workflow)
        self.assertIn('test "$COLLECTION_RESULT" = success', workflow)
        self.assertIn('collection-instrumentation.sh', workflow)
        focus = (ROOT / 'java/src/org/futo/inputmethod/latin/uix/collections/ui/CollectionRestoration.kt').read_text()
        self.assertIn('while (!isVisible(request.recordId, index))', focus)
        self.assertIn('onFocusChanged { focused = it.isFocused }', focus)
        self.assertIn('if (focused) break', focus)

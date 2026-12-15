import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'futox/sync'))
from collection_localization import audit, resources, signature, DRAFT_LOCALES, DIRECTION


class CollectionLocalizationTests(unittest.TestCase):
    def test_current_resource_roster_and_argument_signatures(self):
        report = audit(ROOT / 'java/res')
        self.assertEqual(report['resource_sets'], 92)
        self.assertEqual(report['keys_per_set'], 160)
        for loc in DRAFT_LOCALES:
            self.assertEqual(report['locale_sets'][loc]['identical_candidates'], [], loc)
        self.assertEqual(report['intentional_shared_terms'], 15)
        # Remaining candidates are reported, not counted as complete translations.
        self.assertEqual(report['english_identical_candidates'], sum(len(r['identical_candidates']) for r in report['locale_sets'].values()))

    def test_duplicate_empty_and_invalid_format_refused(self):
        for content in ['<string name="x">x</string><string name="x">y</string>',
                        '<string name="x"></string>', '<string name="x">%s</string>',
                        '<string name="x" translatable="false">x</string>']:
            with self.subTest(content=content), tempfile.TemporaryDirectory() as tmp:
                p = Path(tmp)
                (p / 'strings-futox-fixture.xml').write_text(f'<resources>{content}</resources>')
                with self.assertRaises(ValueError):
                    resources(p)
        self.assertEqual(signature('%2$s %% %1$d %1$d'), [(1, 'd'), (1, 'd'), (2, 's')])

    def test_direction_escapes_not_translation_evidence(self):
        self.assertEqual(DIRECTION.sub('', r'\u2066%2$d × %3$d\u2069'), '%2$d × %3$d')
        self.assertEqual(signature(r'\u2066%2$d × %3$d\u2069'), [(2, 'd'), (3, 'd')])

    def test_scope_and_input_are_independent(self):
        uix = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
        manager = (uix / 'UixManager.kt').read_text()
        self.assertIn('LocalLayoutDirection provides LayoutDirection.Ltr', manager)
        self.assertIn('if (windowImpl.hasPrivateCollectionSession) CollectionLayoutDirection(bar)', manager)
        editor = (uix / 'ActionTextEdit.kt').read_text()
        self.assertIn('textDirection = View.TEXT_DIRECTION_FIRST_STRONG', editor)
        self.assertIn('if (view.layoutDirection != privateLayoutDirection)', editor)
        self.assertNotIn('collectionDisplayFragment', editor)
        self.assertIn('manager.insertSequence(target, record.text)', (uix / 'actions/emoji/SequencePanel.kt').read_text())
        direction = (uix / 'collections/ui/CollectionDirection.kt').read_text()
        self.assertIn('LocalConfiguration.current.layoutDirection', direction)
        self.assertIn('unicodeWrap(value)', direction)

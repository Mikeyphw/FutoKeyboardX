import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'futox/sync'))
from collection_localization import (audit, resources, signature, DRAFT_LOCALES, DIRECTION,
    SHARED_TERMS, CRITICAL_WARNINGS, literal_numbers, validate_resource_text, validate_technical_text)


class CollectionLocalizationTests(unittest.TestCase):
    def test_current_resource_roster_and_argument_signatures(self):
        report = audit(ROOT / 'java/res')
        self.assertEqual(report['resource_sets'], 92)
        self.assertEqual(report['keys_per_set'], 160)
        for loc in DRAFT_LOCALES:
            self.assertEqual(report['locale_sets'][loc]['identical_candidates'], [], loc)
        self.assertEqual(report['intentional_shared_terms'], sum(map(len, SHARED_TERMS.values())))
        self.assertEqual(report['draft_sets'], 31)
        self.assertEqual(report['repeated_label_findings'], 0)
        self.assertEqual(report['critical_warning_candidates'], sum(len(r['critical_warning_candidates']) for r in report['locale_sets'].values()))
        for loc, declarations in SHARED_TERMS.items():
            self.assertFalse(CRITICAL_WARNINGS.intersection(declarations))
            self.assertEqual(set(report['locale_sets'][loc]['intentional_shared_terms']), set(declarations))
        for loc in DRAFT_LOCALES:
            self.assertTrue(report['locale_sets'][loc]['independent_linguistic_review_required'])
            self.assertFalse(report['locale_sets'][loc]['critical_warning_candidates'])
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

    def test_numeric_limits_allow_local_digits_and_grouping_but_not_drift(self):
        self.assertEqual(literal_numbers('Android ۷٫۱'), ('7.1',))
        self.assertEqual(literal_numbers('2\u202f048 pixels'), ('2048',))
        self.assertEqual(literal_numbers('%1$d · %2$s · 16'), ('16',))
        cases = (
            ('futox_import_choose_notice', '16 PNG, WebP, JPEG or GIF', '17 PNG, WebP, JPEG or GIF'),
            ('futox_ig_status_requirements', 'Android 13 and HookLab', 'Android 12 and HookLab'),
            ('futox_ig_status_api', 'Android 13', 'Android 14'),
            ('futox_ig_status_media_size', '8 MiB', '8 MB'),
            ('futox_ig_status_media_size', '8 MiB', '9 MiB'),
            ('futox_ig_status_media_dimensions', '2048 pixels', '2 049 pixels'),
            ('futox_ig_status_standard_api', 'Android 7.1', 'Android 7.0'),
            ('futox_ig_status_media_format', 'PNG or WebP', 'PNG'),
        )
        for name, source, broken in cases:
            with self.subTest(name=name, broken=broken), self.assertRaises(ValueError):
                validate_technical_text(name, source, broken)
        validate_technical_text('futox_ig_status_media_size', '8 MiB', '8 Mio')
        validate_technical_text('futox_ig_status_media_dimensions', '2048 pixels', '۲۰۴۸ پیکسل')
        validate_technical_text('futox_ig_status_standard_api', 'Android 7.1', 'اندروید ۷٫۱')

    def test_android_escape_subset_and_dimension_isolation(self):
        for value in (r"l\'image", r'\"test\"', r'\u2066%2$d × %3$d\u2069', 'l’image'):
            validate_resource_text(value)
        for value in ("l'image", '"test"', r'\u206', r'\z', 'control\x01'):
            with self.subTest(value=value), self.assertRaises(ValueError):
                validate_resource_text(value)
        key = 'futox_sticker_media_info'
        valid = r'%1$s · \u2066%2$d × %3$d\u2069 · %4$d · %5$d'
        validate_technical_text(key, valid, valid)
        for bad in (valid.replace(r'\u2066', ''), valid.replace(r'\u2069', ''),
                    valid.replace(r'\u2066', r'\u202e'), valid.replace('×', 'x'),
                    valid.replace(r'\u2066', r'\u2066\u2066')):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                validate_technical_text(key, valid, bad)

    def test_android_resource_test_covers_every_draft_locale(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        block = test.split('fun collectionLocalizedResourceFormatting()', 1)[1].split('val english', 1)[0]
        import re
        tags = set(re.findall(r'"([a-z]{2}(?:-[A-Z]{2})?)"', block))
        aliases = {'iw': 'he', 'in': 'id'}
        expected = {aliases.get(loc[7:], loc[7:].replace('-r', '-')) for loc in DRAFT_LOCALES}
        self.assertEqual(tags, expected)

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

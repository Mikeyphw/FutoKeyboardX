import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / 'futox/sync'))
from collection_localization import (audit, resources, signature, DRAFT_LOCALES, DIRECTION,
    SHARED_TERMS, CRITICAL_WARNINGS, PRIORITY_WARNINGS, WARNING_DRAFT_LOCALES,
    warning_candidates, acceptance_failed, literal_numbers, validate_resource_text, validate_technical_text,
    terminology_audit, normalized_surface, SURFACE_SHARED_TERMS, TITLE_COUNT_INFLECTIONS)


class CollectionLocalizationTests(unittest.TestCase):
    def test_current_resource_roster_and_argument_signatures(self):
        report = audit(ROOT / 'java/res')
        self.assertEqual(report['resource_sets'], 92)
        self.assertEqual(report['keys_per_set'], 160)
        for loc in DRAFT_LOCALES:
            self.assertEqual(report['locale_sets'][loc]['identical_candidates'], [], loc)
        self.assertEqual(report['intentional_shared_terms'], sum(map(len, SHARED_TERMS.values())))
        self.assertEqual(report['draft_sets'], 86)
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

    def test_full_drafts_are_not_independent_linguistic_acceptance(self):
        report = audit(ROOT / 'java/res')
        self.assertEqual(len(PRIORITY_WARNINGS), 7)
        self.assertEqual(len(CRITICAL_WARNINGS), 27)
        self.assertEqual(report['non_english_sets'], 86)
        self.assertEqual(report['sets_without_priority_warning_candidates'], 86)
        self.assertEqual(report['priority_warning_candidates'], 0)
        self.assertEqual(report['sets_without_critical_warning_candidates'], 86)
        self.assertEqual(report['warning_roster_draft_sets'], 86)
        for loc in WARNING_DRAFT_LOCALES:
            row = report['locale_sets'][loc]
            self.assertFalse(row['critical_warning_candidates'], loc)
            self.assertFalse(row['draft_translation_authored'], loc)
            self.assertTrue(row['identical_candidates'], loc)
            self.assertTrue(row['independent_linguistic_review_required'], loc)
        self.assertEqual(report['critical_warning_candidates'], 0)
        self.assertEqual(report['english_identical_candidates'], 0)
        self.assertFalse(acceptance_failed(report, require_no_priority=True))
        self.assertFalse(acceptance_failed(report, require_no_critical=True))
        self.assertFalse(acceptance_failed(report, require_no_fallback=True))
        self.assertFalse(WARNING_DRAFT_LOCALES)

    def test_warning_gates_distinguish_regression_and_other_deficits(self):
        warning = 'futox_backup_warning'
        other = 'futox_import_share_notice'
        critical, priority = warning_candidates([warning, other, 'ordinary_label'])
        self.assertEqual(critical, sorted([warning, other]))
        self.assertEqual(priority, [warning])
        report = dict(english_identical_candidates=3, repeated_label_findings=0,
                      critical_warning_candidates=2, priority_warning_candidates=1)
        self.assertTrue(acceptance_failed(report, require_no_priority=True))
        self.assertTrue(acceptance_failed(report, require_no_critical=True))
        self.assertFalse(acceptance_failed(report))
        report.update(priority_warning_candidates=0, critical_warning_candidates=0)
        self.assertFalse(acceptance_failed(report, require_no_priority=True, require_no_critical=True))
        self.assertTrue(acceptance_failed(report, require_no_fallback=True))

    def test_terminology_audit_detects_independent_defects(self):
        base = resources(ROOT / 'java/res/values')
        actual = resources(ROOT / 'java/res/values-hi')
        self.assertFalse(terminology_audit('values-hi', base, actual)['distinct_action_collisions'])
        def replace(key, value):
            actual[key] = (actual[key][0], value)
        replace('futox_import_stopping', actual['futox_import_stop'][1] + '…')
        replace('futox_ig_status_title', base['futox_ig_status_title'][1].upper() + '!')
        replace('futox_sticker_title', 'कुछ')
        replace('futox_seq_label', 'Other')
        findings = terminology_audit('values-hi', base, actual)
        self.assertIn('futox_ig_status_title', findings['normalized_english_candidates'])
        self.assertIn('futox_seq_label', findings['script_findings'])
        self.assertIn(['futox_import_stop', 'futox_import_stopping'], findings['distinct_action_collisions'])
        self.assertIn(['futox_sticker_title', 'futox_sticker_pack_count'], findings['title_count_findings'])
        self.assertNotEqual(normalized_surface('कि'), normalized_surface('का'))

    def test_cumulative_terminology_gates_and_exact_exceptions(self):
        report = audit(ROOT / 'java/res')
        self.assertEqual(report['normalized_shared_terms'], sum(map(len, SURFACE_SHARED_TERMS.values())))
        self.assertEqual(report['title_count_inflections'], len(TITLE_COUNT_INFLECTIONS))
        for field in ('normalized_english_candidates', 'script_findings', 'distinct_action_collisions', 'title_count_findings'):
            self.assertEqual(report[field], 0, field)
            self.assertTrue(acceptance_failed(dict(report, **{field: 1}), require_no_fallback=True))
        base = resources(ROOT / 'java/res/values')
        loc, declarations = next(iter(SURFACE_SHARED_TERMS.items()))
        actual = resources(ROOT / 'java/res' / loc)
        key = next(iter(declarations))
        actual[key] = (actual[key][0], 'changed')
        with self.assertRaisesRegex(ValueError, 'Stale normalized shared term'):
            terminology_audit(loc, base, actual)
        loc, key = next(iter(TITLE_COUNT_INFLECTIONS))
        actual = resources(ROOT / 'java/res' / loc)
        actual[key] = (actual[key][0], 'changed')
        with self.assertRaisesRegex(ValueError, 'Stale title/count inflection'):
            terminology_audit(loc, base, actual)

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

    def test_android_resource_test_covers_every_warning_locale(self):
        test = (ROOT / 'tests/src/org/futo/inputmethod/latin/uix/collections/CollectionReturnNavigationTest.kt').read_text()
        block = test.split('fun collectionLocalizedResourceFormatting()', 1)[1].split('val english', 1)[0]
        import re
        report = audit(ROOT / 'java/res')
        aliases = {'iw': 'he', 'in': 'id', 'b+sr+Latn': 'sr-Latn'}
        def tag(loc):
            return aliases.get(loc[7:], loc[7:].replace('-r', '-'))
        def roster(name):
            return set(re.findall(r'"([^"]+)"', re.search(r'val ' + name + r' = (?:listOf|setOf)\((.*?)\)', block, re.S).group(1)))
        def ids(name):
            return set(re.findall(r'R\.string\.(\w+)', re.search(r'val ' + name + r' = intArrayOf\((.*?)\)', block, re.S).group(1)))
        self.assertEqual(roster('tags'), {tag(loc) for loc, row in report['locale_sets'].items() if not row['english_resource_set']})
        self.assertEqual(roster('tags'), {tag(loc) for loc in DRAFT_LOCALES | WARNING_DRAFT_LOCALES})
        body = test.split('fun collectionLocalizedResourceFormatting()', 1)[1]
        self.assertIn('val expectedWarnings = priorityWarnings + remainingWarnings', body)
        self.assertIn('for (id in expectedWarnings)', body)
        self.assertNotIn('completeWarningTags', body)
        self.assertEqual(ids('priorityWarnings'), PRIORITY_WARNINGS)
        self.assertEqual(ids('remainingWarnings'), CRITICAL_WARNINGS - PRIORITY_WARNINGS)
        base = resources(ROOT / 'java/res/values')
        self.assertEqual(ids('allResourceIds'), set(base))
        formats = block.split('val formatArgs =', 1)[1]
        self.assertEqual(set(re.findall(r'R\.string\.(\w+) to arrayOf', formats)),
                         {key for key, (_, value) in base.items() if signature(value)})
        shared = block.split('val sharedTerms =', 1)[1].split('val formatArgs =', 1)[0]
        self.assertEqual(len(re.findall(r'R\.string\.\w+ to ', shared)), sum(map(len, SHARED_TERMS.values())))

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

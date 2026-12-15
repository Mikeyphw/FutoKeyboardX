"""Audit collection locale structure and expose untranslated candidates without claiming linguistic quality."""
import argparse
import json
import re
import unicodedata
import xml.etree.ElementTree as ET
from pathlib import Path

FILES = 'strings-futox-*.xml'
# Current collection strings use explicitly numbered string/integer arguments.
# Reject unsupported conversions instead of silently ignoring them.
FORMAT = re.compile(r'%(?:%|([1-9][0-9]*)\$([ds]))')
DIRECTION = re.compile(r'\\u(?:200[eEfF]|202[a-eA-E]|206[6-9])|[\u200e\u200f\u202a-\u202e\u2066-\u2069]')
DRAFT_LOCALES = frozenset('values-' + locale for locale in (
    'ar iw fa ur pt pt-rBR pt-rPT es es-rAR es-rES es-rMX es-rUS '
    'fr fr-rCA de zh-rCN zh-rHK zh-rTW it nl sv sv-rSE ru ja ko in ms tr pl vi uk '
    'b+sr+Latn bg bs cs da el fi hr hu nb nb-rNO nn-rNO ro sk sr '
    'af be ca et eu gl is lt lv mk sl sq '
    'am as az bn gu hi hy ka kk km kn ky lo ml mn mr my ne or pa si sw ta te th tl uz zu'
).split())

# Exact locale + resource ID + expected literal; no sentence/locale-wide exemptions.
# Borrowed or shared words are legitimate translations in these languages. A change
# to either the source or translation invalidates the declaration and needs review.
STICKER_TERMS = {'futox_sticker_title': 'Stickers',
                 'futox_sticker_pack_count': 'Stickers: %1$d',
                 'futox_sticker_panel_count': 'Stickers: %1$d'}
SHARED_TERMS = {
    **{'values-' + loc: dict(STICKER_TERMS) for loc in 'es es-rAR es-rES es-rMX es-rUS'.split()},
    **{'values-' + loc: {'futox_seq_collections': 'Collections', 'futox_sticker_order_format': 'Format'}
       for loc in ('fr', 'fr-rCA')},
    'values-de': {'futox_seq_text': 'Text', 'futox_sticker_order_format': 'Format'},
    'values-nl': {**STICKER_TERMS, 'futox_seq_label': 'Label'},
    **{'values-' + loc: {'futox_import_destination': 'Destination: %1$s',
                        'futox_seq_text': 'Text', 'futox_sticker_order_format': 'Format'}
       for loc in ('sv', 'sv-rSE')},
    **{'values-' + loc: {'futox_seq_label': 'Label', 'futox_sticker_order_format': 'Format'}
       for loc in ('in', 'ms')},
    'values-ca': {'futox_seq_text': 'Text', 'futox_sticker_order_format': 'Format'},
    'values-pl': {'futox_sticker_order_format': 'Format'},
    'values-b+sr+Latn': {'futox_sticker_order_format': 'Format'},
    'values-bs': {'futox_sticker_order_format': 'Format'},
    'values-cs': {'futox_seq_text': 'Text'},
    'values-da': {'futox_import_destination': 'Destination: %1$s', 'futox_sticker_order_format': 'Format'},
    'values-hr': {'futox_sticker_order_format': 'Format'},
    'values-nb': {'futox_sticker_order_format': 'Format'},
    'values-nb-rNO': {'futox_sticker_order_format': 'Format'},
    'values-nn-rNO': {'futox_sticker_order_format': 'Format'},
    'values-ro': {'futox_seq_text': 'Text', 'futox_sticker_order_format': 'Format'},
    'values-sk': {'futox_seq_text': 'Text'},
    'values-az': {'futox_sticker_order_format': 'Format'},
    'values-uz': {'futox_sticker_order_format': 'Format'},
    'values-tl': {'futox_seq_label': 'Label', 'futox_sticker_order_format': 'Format'},
}
# Localized compounds, hyphenation and French colon spacing can normalize to
# English. Allow only reviewed, exact source/target pairs (not arbitrary casing).
SURFACE_SHARED_TERMS = {
    'values-da': {'futox_ig_status_title': ('Instagram integration', 'Instagram-integration')},
    'values-de': {'futox_ig_status_title': ('Instagram integration', 'Instagram-Integration'),
                  'futox_sticker_details': ('Sticker details', 'Stickerdetails')},
    'values-fr': {'futox_import_destination': ('Destination: %1$s', 'Destination : %1$s')},
    'values-fr-rCA': {'futox_import_destination': ('Destination: %1$s', 'Destination : %1$s')},
    'values-nl': {'futox_sticker_details': ('Sticker details', 'Stickerdetails')},
}
TITLE_COUNT_PAIRS = (('futox_seq_title', 'futox_panel_results'),
                     ('futox_sticker_title', 'futox_sticker_pack_count'))
# Number-neutral count labels may legitimately use a different morphological
# form from the plural title. Bind such exceptions to the exact two strings.
TITLE_COUNT_INFLECTIONS = {
    ('values-as', 'futox_seq_title'): ('ক্ৰমসমূহ', 'ক্ৰম: %1$d'),
    ('values-bn', 'futox_seq_title'): ('ক্রমসমূহ', 'ক্রম: %1$d'),
    ('values-gu', 'futox_sticker_title'): ('સ્ટિકર', 'સ્ટિકરો: %1$d'),
    ('values-mn', 'futox_seq_title'): ('Дарааллууд', 'Дараалал: %1$d'),
    ('values-ne', 'futox_seq_title'): ('क्रमहरू', 'क्रम: %1$d'),
    ('values-ne', 'futox_sticker_title'): ('स्टिकरहरू', 'स्टिकर: %1$d'),
    ('values-or', 'futox_seq_title'): ('କ୍ରମଗୁଡ଼ିକ', 'କ୍ରମ: %1$d'),
}
# Script-presence checks are a narrow wrong-language/copy-paste guard, not a
# language identifier. Latin technical names can coexist with local text.
EXPECTED_SCRIPTS = {
    'am': ('ETHIOPIC',), 'as': ('BENGALI',), 'bn': ('BENGALI',),
    **{loc: ('CYRILLIC',) for loc in 'be bg kk ky mk mn ru sr uk'.split()},
    'el': ('GREEK',), **{loc: ('ARABIC',) for loc in ('ar', 'fa', 'ur')},
    'gu': ('GUJARATI',), **{loc: ('DEVANAGARI',) for loc in ('hi', 'mr', 'ne')},
    'hy': ('ARMENIAN',), 'iw': ('HEBREW',),
    'ja': ('CJK', 'HIRAGANA', 'KATAKANA'), 'ka': ('GEORGIAN',), 'km': ('KHMER',),
    'kn': ('KANNADA',), 'ko': ('HANGUL', 'CJK'), 'lo': ('LAO',), 'ml': ('MALAYALAM',),
    'my': ('MYANMAR',), 'or': ('ORIYA',), 'pa': ('GURMUKHI',), 'si': ('SINHALA',),
    'ta': ('TAMIL',), 'te': ('TELUGU',), 'th': ('THAI',), 'zh': ('CJK',),
}
LIMITS = {'futox_import_choose_notice': ('16',),
          'futox_ig_status_requirements': ('13',),
          'futox_ig_status_api': ('13',),
          'futox_ig_status_media_size': ('8',),
          'futox_ig_status_media_dimensions': ('2048',),
          'futox_ig_status_standard_api': ('7.1',)}
TECHNICAL_TERMS = ('PNG', 'WebP', 'JPEG', 'GIF', 'MIME', 'HookLab')
# Binary mebibyte, not decimal MB. Localized abbreviations used by the drafts.
BINARY_UNITS = ('MiB', 'Mio', 'МиБ', 'МіБ')
REPEATED_LABELS = (('futox_sticker_play', 'futox_sticker_panel_play'),
                   ('futox_sticker_pack_count', 'futox_sticker_panel_count'))
CRITICAL_WARNINGS = frozenset(('futox_backup_warning', 'futox_backup_cleanup_confirm',
    'futox_backup_failed', 'futox_backup_restore_confirm', 'futox_backup_review_notice',
    'futox_backup_busy_notice', 'futox_backup_export_uncertain', 'futox_backup_restore_uncertain',
    'futox_sticker_batch_remove_confirm', 'futox_sticker_batch_delete_confirm',
    'futox_sticker_batch_partial', 'futox_import_share_notice', 'futox_import_review_notice',
    'futox_import_uncertain_notice', 'futox_panel_no_history', 'futox_panel_clear_confirm',
    'futox_sticker_panel_native_note', 'futox_ig_status_requirements', 'futox_ig_status_no_fallback',
    'futox_ig_status_result_native_accepted', 'futox_ig_status_result_rejected',
    'futox_ig_status_result_invalid', 'futox_ig_status_result_error', 'futox_ig_status_prepare_failed',
    'futox_sticker_editor_accepted', 'futox_sticker_editor_unconfirmed', 'futox_sticker_pack_delete'))
# Drafted across every supported non-English configuration in the warning-first batch.
# These are explicit source resource IDs, not an exemption from translation review.
PRIORITY_WARNINGS = frozenset((
    'futox_backup_busy_notice', 'futox_backup_warning',
    'futox_ig_status_no_fallback', 'futox_ig_status_result_native_accepted',
    'futox_sticker_batch_delete_confirm', 'futox_sticker_batch_remove_confirm',
    'futox_sticker_panel_native_note',
))
# No warning-only draft sets remain. Keep the separate category so future
# partial translations cannot be represented as fully populated locale sets.
WARNING_DRAFT_LOCALES = frozenset()


def warning_candidates(identical):
    """Classify untranslated candidates; do not claim semantic correctness."""
    return (sorted(CRITICAL_WARNINGS.intersection(identical)),
            sorted(PRIORITY_WARNINGS.intersection(identical)))


ANDROID_ESCAPE = re.compile(r"""\\(?:[nt\\'"@?]|u[0-9a-fA-F]{4})""")


def validate_resource_text(text):
    """Conservative syntax subset for this roster (not a replacement for AAPT2)."""
    i = 0
    while i < len(text):
        if text[i] == '\\':
            match = ANDROID_ESCAPE.match(text, i)
            if not match:
                raise ValueError(f'Unsupported Android resource escape in {text!r}')
            i = match.end()
            continue
        if text[i] in "'\"" or unicodedata.category(text[i]) == 'Cc':
            raise ValueError(f'Unescaped quote or control in Android resource {text!r}')
        i += 1


def literal_numbers(text):
    """Handle Unicode decimal digits, localized decimal marks, and grouped thousands."""
    text = DIRECTION.sub('', FORMAT.sub('', text))
    text = ''.join(str(unicodedata.decimal(c)) if c.isdecimal() else c for c in text)
    text = re.sub(r'(?<![0-9])([0-9]{1,3})[ \u00a0\u202f](?=[0-9]{3}(?![0-9]))', r'\1', text)
    return tuple(re.findall(r'[0-9]+(?:[.,٫][0-9]+)?', text.replace('٫', '.').replace(',', '.')))


def validate_technical_text(name, source, text):
    if name in LIMITS and literal_numbers(text) != LIMITS[name]:
        raise ValueError(f'Numeric compatibility limit mismatch: {name}: {text!r}')
    if name == 'futox_ig_status_media_size' and not any(
            re.search(r'(?<!\w)' + re.escape(unit) + r'(?!\w)', text) for unit in BINARY_UNITS):
        raise ValueError(f'Binary media unit mismatch: {text!r}')
    for token in TECHNICAL_TERMS:
        if token in source and token not in text:
            raise ValueError(f'Missing technical literal {token}: {name}: {text!r}')
    if name == 'futox_sticker_media_info':
        decoded = re.sub(r'\\u([0-9a-fA-F]{4})', lambda m: chr(int(m[1], 16)), text)
        # Exactly one LTR isolate for dimensions, not a bidi override or duplicated marks.
        if ('\u2066%2$d × %3$d\u2069' not in decoded or
                decoded.count('\u2066') != 1 or decoded.count('\u2069') != 1 or
                any(c in decoded for c in '\u202a\u202b\u202c\u202d\u202e\u2067\u2068')):
            raise ValueError(f'Invalid dimension isolation: {text!r}')


def signature(text):
    args = []
    index = 0
    while True:
        start = text.find('%', index)
        if start < 0:
            return sorted(args)
        match = FORMAT.match(text, start)
        if not match:
            raise ValueError(f'Unsupported or malformed format token in {text!r}')
        if match.group(1):
            args.append((int(match.group(1)), match.group(2)))
        index = match.end()


def resources(directory):
    rows = {}
    for file in sorted(directory.glob(FILES)):
        root = ET.parse(file).getroot()
        if root.tag != 'resources':
            raise ValueError(f'Not a resources document: {file}')
        for entry in root:
            name = entry.get('name')
            if entry.tag != 'string' or not name or name in rows or len(entry):
                raise ValueError(f'Unsupported or duplicate entry in {file}: {name}')
            text = entry.text or ''
            if not text.strip() or entry.get('translatable') == 'false' or 'ignore' in str(entry.attrib):
                raise ValueError(f'Empty or suppressed resource: {file}:{name}')
            # Explicit argument signature validated even in English.
            signature(text)
            validate_resource_text(text)
            rows[name] = (file.name, text)
    return rows


def normalized_surface(text):
    """Compare wording despite case, spacing or punctuation, retaining marks."""
    text = unicodedata.normalize('NFKC', DIRECTION.sub('', text)).casefold()
    return ''.join(ch for ch in text if unicodedata.category(ch)[0] in 'LMN')


def terminology_audit(locale, base, actual):
    """Triage terminology drift and collapsed distinct actions, not fluency."""
    near_english, surface_shared, script_findings = [], [], []
    distinct = {}
    for key, (_, text) in actual.items():
        expected = base[key][1]
        surface = normalized_surface(text)
        declaration = SURFACE_SHARED_TERMS.get(locale, {}).get(key)
        if declaration is not None:
            if (expected, text) != declaration or normalized_surface(expected) != surface or text == expected:
                raise ValueError(f'Stale normalized shared term: {locale}:{key}')
            surface_shared.append(key)
        elif (key not in SHARED_TERMS.get(locale, {}) and text != expected and
              normalized_surface(expected) == surface):
            near_english.append(key)
        distinct.setdefault(surface, []).append(key)
        prefixes = EXPECTED_SCRIPTS.get(locale.removeprefix('values-').split('-')[0])
        if prefixes and not any(unicodedata.category(ch).startswith('L') and
                                unicodedata.name(ch, '').startswith(prefixes) for ch in text):
            script_findings.append(key)
    # Several IDs may intentionally have identical English wording. Different
    # source meanings must not collapse to the same target wording.
    collisions = [sorted(keys) for keys in distinct.values() if len(keys) > 1 and
                  len({normalized_surface(base[key][1]) for key in keys}) > 1]
    drift, inflections = [], []
    for title, count in TITLE_COUNT_PAIRS:
        pair = (actual[title][1], actual[count][1])
        allowed = TITLE_COUNT_INFLECTIONS.get((locale, title))
        if allowed is not None:
            if pair != allowed:
                raise ValueError(f'Stale title/count inflection: {locale}:{title}')
            inflections.append([title, count])
        elif normalized_surface(pair[0]) != normalized_surface(FORMAT.sub('', pair[1])):
            drift.append([title, count])
    return {'normalized_english_candidates': sorted(near_english),
            'normalized_shared_terms': sorted(surface_shared),
            'script_findings': sorted(script_findings),
            'distinct_action_collisions': sorted(collisions),
            'title_count_findings': drift, 'title_count_inflections': inflections}


def audit(root):
    base = resources(root / 'values')
    if not base:
        raise ValueError('Missing default collection resources')
    directories = sorted(p for p in root.glob('values*') if p.is_dir() and any(p.glob(FILES)))
    results = {}
    for directory in directories:
        actual = resources(directory)
        if actual.keys() != base.keys():
            raise ValueError(f'{directory.name}: missing {sorted(base.keys()-actual.keys())}, extra {sorted(actual.keys()-base.keys())}')
        identical, accepted = [], []
        for name, (file, expected) in base.items():
            actual_file, text = actual[name]
            if file != actual_file or signature(text) != signature(expected):
                raise ValueError(f'{directory.name}:{name}: resource group or argument mismatch')
            validate_technical_text(name, expected, text)
            declared = SHARED_TERMS.get(directory.name, {}).get(name)
            if declared is not None:
                if text != declared or expected != declared or name in CRITICAL_WARNINGS:
                    raise ValueError(f'Stale or unsafe shared term: {directory.name}:{name}')
                accepted.append(name)
            elif DIRECTION.sub('', text) == DIRECTION.sub('', expected):
                identical.append(name)
        english = directory.name == 'values' or directory.name.startswith('values-en')
        terminology = (dict.fromkeys(('normalized_english_candidates', 'normalized_shared_terms',
            'script_findings', 'distinct_action_collisions', 'title_count_findings', 'title_count_inflections'), [])
            if english else terminology_audit(directory.name, base, actual))
        critical, priority = warning_candidates([] if english else
            set(identical) | set(terminology['normalized_english_candidates']))
        results[directory.name] = {
            'english_resource_set': english,
            'draft_translation_authored': directory.name in DRAFT_LOCALES,
            'identical_candidates': [] if english else identical,
            'intentional_shared_terms': accepted,
            'critical_warning_candidates': critical,
            'priority_warning_candidates': priority,
            'warning_roster_draft_authored': directory.name in DRAFT_LOCALES | WARNING_DRAFT_LOCALES,
            'repeated_label_findings': [[a, b] for a, b in REPEATED_LABELS if actual[a][1] != actual[b][1]],
            'independent_linguistic_review_required': not english,
            **terminology,
        }
    for locale, declarations in SHARED_TERMS.items():
        if locale not in DRAFT_LOCALES or not declarations.keys() <= base.keys():
            raise ValueError(f'Stale shared-term declaration: {locale}')
    if not SURFACE_SHARED_TERMS.keys() <= results.keys() or any(
            not declarations.keys() <= base.keys() for declarations in SURFACE_SHARED_TERMS.values()):
        raise ValueError('Stale normalized shared-term roster')
    if any(locale not in results or title not in dict(TITLE_COUNT_PAIRS)
           for locale, title in TITLE_COUNT_INFLECTIONS):
        raise ValueError('Stale title/count inflection roster')
    missing_drafts = DRAFT_LOCALES - results.keys()
    if missing_drafts:
        raise ValueError(f'Missing draft locale sets: {sorted(missing_drafts)}')
    if any(results[locale]['identical_candidates'] or results[locale]['repeated_label_findings'] for locale in DRAFT_LOCALES):
        raise ValueError('Unexpected English-identical candidates or inconsistent repeated labels in translated drafts')
    if not PRIORITY_WARNINGS <= CRITICAL_WARNINGS or not CRITICAL_WARNINGS <= base.keys():
        raise ValueError('Invalid critical/priority warning resource roster')
    if DRAFT_LOCALES & WARNING_DRAFT_LOCALES or not WARNING_DRAFT_LOCALES <= results.keys():
        raise ValueError('Invalid partially translated warning locale roster')
    return {'resource_sets': len(results), 'keys_per_set': len(base),
            'non_english_sets': sum(not r['english_resource_set'] for r in results.values()),
            'sets_with_english_identical_candidates': sum(bool(r['identical_candidates']) for r in results.values()),
            'english_identical_candidates': sum(len(r['identical_candidates']) for r in results.values()),
            'intentional_shared_terms': sum(len(r['intentional_shared_terms']) for r in results.values()),
            'draft_sets': len(DRAFT_LOCALES),
            'critical_warning_candidates': sum(len(r['critical_warning_candidates']) for r in results.values()),
            'priority_warning_candidates': sum(len(r['priority_warning_candidates']) for r in results.values()),
            'sets_without_critical_warning_candidates': sum(not r['english_resource_set'] and not r['critical_warning_candidates'] for r in results.values()),
            'sets_without_priority_warning_candidates': sum(not r['english_resource_set'] and not r['priority_warning_candidates'] for r in results.values()),
            'warning_roster_draft_sets': len(DRAFT_LOCALES | WARNING_DRAFT_LOCALES),
            'repeated_label_findings': sum(len(r['repeated_label_findings']) for r in results.values()),
            **{field: sum(len(r[field]) for r in results.values()) for field in (
                'normalized_english_candidates', 'normalized_shared_terms', 'script_findings',
                'distinct_action_collisions', 'title_count_findings', 'title_count_inflections')},
            'locale_sets': results}


def acceptance_failed(report, *, require_no_fallback=False, require_no_critical=False,
                      require_no_priority=False):
    """Independent opt-in acceptance thresholds; none certifies fluency."""
    return bool((require_no_fallback and any(report[field] for field in ('english_identical_candidates',
                    'repeated_label_findings', 'normalized_english_candidates', 'script_findings',
                    'distinct_action_collisions', 'title_count_findings'))) or
                (require_no_critical and report['critical_warning_candidates']) or
                (require_no_priority and report['priority_warning_candidates']))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--res', type=Path, default=Path(__file__).resolve().parents[2] / 'java/res')
    parser.add_argument('--require-no-fallback-candidates', action='store_true', help='Fail on untranslated candidates or terminology consistency findings; does not establish linguistic acceptance.')
    parser.add_argument('--require-no-critical-warning-candidates', action='store_true', help='Fail if any critical warning remains English-identical.')
    parser.add_argument('--require-no-priority-warning-candidates', action='store_true', help='Fail if any of the seven priority warnings remains English-identical.')
    args = parser.parse_args()
    report = audit(args.res)
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return int(acceptance_failed(report, require_no_fallback=args.require_no_fallback_candidates,
        require_no_critical=args.require_no_critical_warning_candidates,
        require_no_priority=args.require_no_priority_warning_candidates))


if __name__ == '__main__':
    raise SystemExit(main())

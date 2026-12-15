"""Audit collection locale structure and expose untranslated candidates without claiming linguistic quality."""
import argparse
import json
import re
import xml.etree.ElementTree as ET
from pathlib import Path

FILES = 'strings-futox-*.xml'
# Current collection strings use explicitly numbered string/integer arguments.
# Reject unsupported conversions instead of silently ignoring them.
FORMAT = re.compile(r'%(?:%|([1-9][0-9]*)\$([ds]))')
DIRECTION = re.compile(r'\\u(?:200[eEfF]|202[a-eA-E]|206[6-9])|[\u200e\u200f\u202a-\u202e\u2066-\u2069]')
DRAFT_LOCALES = frozenset({'values-ar', 'values-iw', 'values-fa', 'values-ur',
    'values-pt', 'values-pt-rBR', 'values-pt-rPT', 'values-es', 'values-es-rAR', 'values-es-rES', 'values-es-rMX', 'values-es-rUS'})
# Spanish uses the established borrowed product term Sticker; these exact matches
# are intentional, not evidence of English fallback. Do not generalize this to other keys.
SPANISH_SHARED = frozenset({'futox_sticker_title', 'futox_sticker_pack_count', 'futox_sticker_panel_count'})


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
            rows[name] = (file.name, text)
    return rows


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
            if DIRECTION.sub('', text) == DIRECTION.sub('', expected):
                if directory.name.startswith('values-es') and name in SPANISH_SHARED:
                    accepted.append(name)
                else:
                    identical.append(name)
        english = directory.name == 'values' or directory.name.startswith('values-en')
        results[directory.name] = {
            'english_resource_set': english,
            'draft_translation_authored': directory.name in DRAFT_LOCALES,
            'identical_candidates': [] if english else identical,
            'intentional_shared_terms': accepted,
        }
    missing_drafts = DRAFT_LOCALES - results.keys()
    if missing_drafts:
        raise ValueError(f'Missing draft locale sets: {sorted(missing_drafts)}')
    if any(results[locale]['identical_candidates'] for locale in DRAFT_LOCALES):
        raise ValueError('Unexpected English-identical candidates in newly translated drafts')
    return {'resource_sets': len(results), 'keys_per_set': len(base),
            'non_english_sets': sum(not r['english_resource_set'] for r in results.values()),
            'sets_with_english_identical_candidates': sum(bool(r['identical_candidates']) for r in results.values()),
            'english_identical_candidates': sum(len(r['identical_candidates']) for r in results.values()),
            'intentional_shared_terms': sum(len(r['intentional_shared_terms']) for r in results.values()),
            'locale_sets': results}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--res', type=Path, default=Path(__file__).resolve().parents[2] / 'java/res')
    parser.add_argument('--require-no-fallback-candidates', action='store_true', help='Fail if any untranslated candidate remains; does not establish linguistic acceptance.')
    args = parser.parse_args()
    report = audit(args.res)
    print(json.dumps(report, ensure_ascii=False, indent=2))
    return int(args.require_no_fallback_candidates and report['english_identical_candidates'] != 0)


if __name__ == '__main__':
    raise SystemExit(main())

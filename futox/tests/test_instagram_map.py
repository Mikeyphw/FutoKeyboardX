"""Static map verification never authorizes runtime dispatch."""
import hashlib
import importlib.util
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / 'instagram'
SPEC = importlib.util.spec_from_file_location('futox_verify_apk', ROOT / 'verify_apk.py')
MODULE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MODULE)


class InstagramMapTests(unittest.TestCase):
    def test_reviewed_map_has_no_dispatch_authority(self):
        model = json.loads((ROOT / 'ime-map.json').read_text())
        self.assertIs(model['dispatch_authorized'], False)
        self.assertEqual(model['runtime_acceptance'], 'NOT_OBSERVED')
        self.assertEqual(len(model['methods']), 32)
        methods = {(row['class'], row['name']): row for row in model['methods']}
        listener = methods['LX/0C7h;', 'G9h']
        self.assertEqual(listener['parameters'], ['LX/00aQ;'])
        self.assertEqual(listener['return'], 'Z')
        self.assertEqual(methods['LX/06Yb;', 'A07']['return'], 'Lcom/instagram/model/direct/DirectThreadKey;')
        self.assertTrue({('LX/06Yb;', 'A0G'), ('LX/06Yb;', 'A0I'),
                         ('LX/07CL;', '<init>'), ('LX/06Zw;', 'A0B'), ('LX/07WG;', 'A03'),
                         ('LX/060A;', 'A0V'),
                         ('Lcom/instagram/ui/widget/textview/ComposerAutoCompleteTextView;', 'onCreateInputConnection')} <= methods.keys())
        self.assertTrue(all(row['dex'] in model['dex'] for row in model['methods']))

    def test_explicit_native_route_is_separate_from_standard_action(self):
        source = ROOT.parents[1] / 'java/src/org/futo/inputmethod/latin/uix'
        action = (source / 'Action.kt').read_text()
        manager = (source / 'UixManager.kt').read_text()
        self.assertIn('fun deliverNativeSticker(target: StickerTarget, uri: Uri, animated: Boolean)', action)
        self.assertIn('override fun deliverNativeSticker(target: StickerTarget, uri: Uri, animated: Boolean): StickerDeliveryResult =\n        StickerDelivery.sendNative(latinIME, target, ::captureStickerTarget, uri, animated)', manager)
        self.assertIn('override fun deliverSticker(target: StickerTarget, uri: Uri, animated: Boolean): StickerDeliveryResult =\n        StickerDelivery.send(latinIME, target, ::captureStickerTarget, uri, animated)', manager)

    def test_unreviewed_apk_and_symlink_are_refused(self):
        model = json.loads((ROOT / 'ime-map.json').read_text())
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / 'unreviewed.apk'
            apk.write_bytes(b'not reviewed')
            with self.assertRaisesRegex(ValueError, 'identity differs'):
                MODULE.verify(apk, model)
            link = Path(directory) / 'linked.apk'
            link.symlink_to(apk)
            with self.assertRaisesRegex(ValueError, 'ordinary file'):
                MODULE.verify(link, model)

    def test_dispatch_authority_and_duplicate_dex_refused(self):
        with tempfile.TemporaryDirectory() as directory:
            apk = Path(directory) / 'fixture.apk'
            with zipfile.ZipFile(apk, 'w') as archive:
                archive.writestr('classes.dex', b'dex\n')
                with self.assertWarns(UserWarning):
                    archive.writestr('classes.dex', b'dex\n')
            model = {'apk_size': apk.stat().st_size, 'apk_sha256': MODULE.sha(apk),
                     'dispatch_authorized': False, 'runtime_acceptance': 'NOT_OBSERVED',
                     'dex': {'classes.dex': hashlib.sha256(b'dex\n').hexdigest()}, 'methods': []}
            with self.assertRaisesRegex(ValueError, 'duplicate'):
                MODULE.verify(apk, model)
            with self.assertRaisesRegex(ValueError, 'cannot authorize'):
                MODULE.verify(apk, {**model, 'dispatch_authorized': True})

"""O07 keyboard/companion protocol wiring; device and recipient acceptance are separate."""
import json
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
STICKERS = UIX / 'stickers'
A = '{http://schemas.android.com/apk/res/android}'


class InstagramNativeIntegrationTests(unittest.TestCase):
    def test_installed_identity_matches_reviewed_static_map(self):
        reviewed = json.loads((ROOT / 'futox/instagram/ime-map.json').read_text())
        policy = (STICKERS / 'StickerDeliveryPolicy.kt').read_text()
        for key, field in [('INSTAGRAM_PACKAGE', 'package'), ('INSTAGRAM_VERSION_NAME', 'version_name'),
                           ('INSTAGRAM_SIGNER', 'signer_sha256_android_33_plus')]:
            self.assertIn(f'const val {key} = "{reviewed[field]}"', policy)
        for key, field in [('INSTAGRAM_VERSION_CODE', 'version_code'), ('INSTAGRAM_APK_SIZE', 'apk_size')]:
            self.assertIn(f'const val {key} = {reviewed[field]}L', policy)
        self.assertFalse(reviewed['dispatch_authorized'])
        delivery = (STICKERS / 'StickerDelivery.kt').read_text()
        for guard in ('Build.VERSION.SDK_INT < 33', 'PackageManager.GET_SIGNING_CERTIFICATES',
                      'signing.hasMultipleSigners()', 'signing.apkContentsSigners',
                      'MessageDigest.getInstance("SHA-256")', 'app.splitSourceDirs.isNullOrEmpty()',
                      'File(app.sourceDir).length()', 'reviewedInstagram(context)'):
            self.assertIn(guard, delivery)
        manifest = ET.parse(ROOT / 'java/AndroidManifest.xml').getroot()
        self.assertIn('com.instagram.android', [x.get(A + 'name') for x in manifest.findall('queries/package')])
        self.assertNotIn('android.permission.QUERY_ALL_PACKAGES', [x.get(A + 'name') for x in manifest.findall('uses-permission')])

    def test_native_and_standard_routes_are_separately_selected_and_bound(self):
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertEqual(panel.count('manager.deliverNativeSticker('), 1)
        self.assertEqual(panel.count('manager.deliverSticker('), 1)
        self.assertIn('onClick = { send(record, native = true) }', panel)
        self.assertIn('onClick = { send(record) }', panel)
        self.assertIn('if (accepted && !native && target.recordRecent', panel)
        # OUI10 uses fail-closed negative guards before preparation and
        # immediately before dispatch; a diagnostic READY label is not authority.
        start = panel.index('fun send(record:')
        prepare = panel.index('StickerShareProvider.prepare(', start)
        dispatch = panel.index('val result = if (native)', prepare)
        before_prepare = panel[start:prepare]
        before_dispatch = panel[prepare:dispatch]
        self.assertIn('!target.acceptsNative(record)', before_prepare)
        self.assertIn('if (manager.captureStickerTarget()?.let(target::matchesNative) != true)', before_prepare)
        self.assertIn('revoke(); return', before_prepare)
        self.assertIn('(native && manager.captureStickerTarget()?.let(target::matchesNative) != true)', before_dispatch)
        self.assertIn('!manager.isStickerTargetCurrent(target)', before_dispatch)
        self.assertIn('revoke(); return@launch', before_dispatch)
        self.assertIn('manager.captureStickerTarget()?.let(captured::matchesNative) == true', panel)
        self.assertIn('mediaStatus == NativeMediaStatus.READY && target?.acceptsNative(record) == true', panel)
        self.assertIn('::sessionAuthorized, native', panel)
        self.assertRegex(panel, r'(?s)if \(native\) manager\.deliverNativeSticker\(.*?\)\s+else manager\.deliverSticker\(')
        delivery = (STICKERS / 'StickerDelivery.kt').read_text()
        self.assertEqual(delivery.count('.commitContent('), 1)
        self.assertIn('if (native) target.nativeToken else null', delivery)
        self.assertIn('uri.authority != "${context.packageName}.futox.stickers"', delivery)
        self.assertIn('prepared.animated != animated', delivery)
        self.assertIn('putString(StickerDeliveryPolicy.NATIVE_TOKEN, target.nativeToken)', delivery)
        self.assertIn('putString(StickerDeliveryPolicy.NATIVE_REQUEST, UUID.randomUUID().toString())', delivery)
        provider = (STICKERS / 'StickerShareProvider.kt').read_text()
        self.assertIn('leases.claim(value, uid, recipient, nativeEditorToken)', provider)
        self.assertIn('leases.issue(record, capability, uid, native)', provider)
        self.assertNotIn('grantUriPermission(', provider)
        lease = (STICKERS / 'StickerLeaseTable.kt').read_text()
        self.assertIn('entry.nativeEditorToken != nativeEditorToken || !claimed.add(token)', lease)
        self.assertIn('claimed.retainAll(entries.keys)', lease)

    def test_behavior_checks_are_registered(self):
        wrapper = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/StickerStaticTest.kt').read_text()
        main = (ROOT / 'futox/tests/kotlin/StickerStaticChecksMain.kt').read_text()
        for case in ('reviewedNativeStickerAdmission', 'nativeLeaseRouteAndSingleDispatch'):
            self.assertIn('@Test fun ' + case, wrapper)
            self.assertIn('::' + case, main)
        policy = (STICKERS / 'StickerDeliveryPolicy.kt').read_text()
        self.assertRegex(policy, r'(?s)nativeMediaWithinLimits\(record: StickerRecord\).*?!record.media.animated')


if __name__ == '__main__':
    unittest.main()

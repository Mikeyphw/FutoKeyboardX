"""Production wiring; JVM behavior and hosted/device acceptance are separate."""
import unittest
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
STICKERS = UIX / 'stickers'


class AnimatedStickerIntegrationTests(unittest.TestCase):
    def test_original_media_and_explicit_playback(self):
        local = (STICKERS / 'LocalStickers.kt').read_text()
        self.assertIn('if (Build.VERSION.SDK_INT >= 28)', local)
        self.assertIn('get(context).read(record, permitted)', local)
        self.assertIn('ImageDecoder.decodeDrawable', local)
        self.assertIn('info.isAnimated', local)
        self.assertIn('decoder.setTargetSize(plan.width, plan.height)', local)
        self.assertIn('drawable.repeatCount = 0', local)
        self.assertNotIn('.compress(', local)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        # OUI09 allows animation only in the selected detail, and only while
        # the panel is idle and the temporary search connection has been released.
        self.assertEqual(panel.count('animationControls = enabled'), 1)
        self.assertIn('val enabled = !busy && !searchActive()', panel)
        self.assertRegex(panel, r'(?s)StickerPreview\(manager, record, StickerLimits\.PREVIEW_EDGE,.*?animationControls = enabled, decorative = false, authorized = ::sessionAuthorized, playbackOwner = parentOpen\)')
        self.assertRegex(panel, r'StickerPreview\(manager, item, StickerLimits\.THUMBNAIL_EDGE, [^\n]+\)')
        self.assertNotIn('animationControls = true', panel)
        self.assertIn('animationControls: Boolean = false', panel)
        self.assertIn('val canPlay = animationControls && StickerAnimationPlan.available', panel)
        playback = (STICKERS / 'RememberStickerPlayback.kt').read_text()
        self.assertIn('if (!canPlay) playback.stop()', playback)
        self.assertIn('if (canPlay && playback != null && playback.playing && drawable != null)', panel)
        self.assertIn('onClick = playback::toggle', panel)
        self.assertIn('delay(StickerAnimationPlan.MAX_PLAYBACK_MS)', playback)
        self.assertIn('if (request !== ticket) return', playback)
        self.assertIn('request === ticket && permitted() && allowed() && previewVisible', playback)
        self.assertIn('playback.bind(it, drawable)', panel)
        self.assertIn('LocalCollections.unlocked(context)', panel)
        view = (STICKERS / 'StickerAnimationView.kt').read_text()
        for token in ('onDetachedFromWindow', 'SequenceLockObserver(context)', 'timer.removeCallbacks(expire)',
                      'Animatable)?.stop()', 'setImageDrawable(null)', 'onWindowVisibilityChanged',
                      'if (started || !isAttachedToWindow'):
            self.assertIn(token, view)

    def test_hf01_preview_uses_appcompat(self):
        view = (STICKERS / 'StickerAnimationView.kt').read_text()
        self.assertIn('import androidx.appcompat.widget.AppCompatImageView', view)
        self.assertIn('class StickerAnimationView(context: Context) : AppCompatImageView(context)', view)
        self.assertNotIn('import android.widget.ImageView', view)
        self.assertNotIn('SuppressLint', view)
        self.assertIn('androidx.appcompat:appcompat:', (ROOT / 'build.gradle').read_text())

    def test_hf01_static_compatibility_message(self):
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        # OUI10 distinguishes each standard-route refusal instead of reusing
        # the former generic static-image warning. Search teardown is included.
        self.assertIn('fun searchActive() = editingSearch || searchReleasing', panel)
        self.assertIn('val enabled = !busy && !searchActive()', panel)
        self.assertIn('target?.takeIf { !searchActive() && manager.isStickerTargetCurrent(it) }', panel)
        self.assertIn('?.compatibility(record.media.format.mime, record.media.animated)', panel)
        self.assertIn('if (compatibility != StickerDeliveryPolicy.Compatibility.SUPPORTED)', panel)
        self.assertIn('stringResource(standardCompatibilityLabel(compatibility))', panel)
        self.assertIn('val supported = enabled && target != null && manager.isStickerTargetCurrent(target) && target.accepts(record.media.format.mime, record.media.animated)', panel)
        self.assertIn('Button(enabled = supported, onClick = { send(record) }', panel)
        labels = (UIX / 'actions/InstagramRouteLabels.kt').read_text()
        resources = ET.parse(ROOT / 'java/res/values/strings-futox-oui10.xml').getroot()
        strings = {row.get('name'): row.text for row in resources.findall('string')}
        for reason, suffix in (
            ('NO_EDITOR', 'editor'), ('API_UNSUPPORTED', 'api'),
            ('FORMAT_UNSUPPORTED', 'format'), ('PROFILE_UNSUPPORTED', 'profile'),
            ('EXACT_MIME_REQUIRED', 'exact'), ('MIME_UNSUPPORTED', 'mime'),
        ):
            resource = 'futox_ig_status_standard_' + suffix
            self.assertIn(f'Compatibility.{reason} -> R.string.{resource}', labels)
            self.assertTrue(strings[resource].strip())
        self.assertIn('Compatibility.SUPPORTED -> R.string.futox_sticker_panel_standard_ready', labels)
        self.assertIn('explicitly advertise', strings['futox_ig_status_standard_exact'])
        self.assertIn('original image MIME type', strings['futox_ig_status_standard_mime'])

    def test_capability_snapshot_and_actual_original_binding(self):
        provider = (STICKERS / 'StickerShareProvider.kt').read_text()
        self.assertIn('leases.issue(record, capability, uid, native)', provider)
        self.assertIn('leases.claim(value, uid, recipient, nativeEditorToken)?.record?.media', provider)
        delivery = (STICKERS / 'StickerDelivery.kt').read_text()
        self.assertIn('StickerShareProvider.preparedMedia(context, uri, target.packageName,', delivery)
        self.assertIn('prepared.animated != animated', delivery)
        self.assertIn('!latest.accepts(mime, animated)', delivery)
        self.assertIn('target.matches(latest)', delivery)
        self.assertEqual(delivery.count('.commitContent('), 1)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('StickerShareProvider.prepare(context, record, target.capability', panel)
        self.assertEqual(panel.count('manager.deliverSticker('), 1)
        self.assertEqual(panel.count('manager.deliverNativeSticker('), 1)
        self.assertIn('!record.media.animated', (STICKERS / 'StickerDeliveryPolicy.kt').read_text())
        self.assertIn('StickerShareProvider.revoke(', panel)

    def test_behavior_checks_registered_for_hosted_and_standalone(self):
        checks = (
            ('animatedEditorCompatibility', 'CollectionStoreTest.kt', 'CollectionChecksMain.kt', 'collections'),
            ('animatedOriginalFidelity', 'StickerTest.kt', 'StickerChecksMain.kt', 'stickers'),
            ('animationPreviewBounds', 'StickerTest.kt', 'StickerChecksMain.kt', 'stickers'),
            ('animatedCapabilityBoundToEditor', 'StickerStaticTest.kt', 'StickerStaticChecksMain.kt', 'stickers'),
        )
        for name, junit, main, group in checks:
            self.assertIn('@Test fun ' + name, (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix' / group / junit).read_text())
            self.assertIn('::' + name, (ROOT / 'futox/tests/kotlin' / main).read_text())

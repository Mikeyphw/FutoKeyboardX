"""Production wiring; JVM behavior and hosted/device acceptance are separate."""
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
STICKERS = UIX / 'stickers'


class AnimatedStickerIntegrationTests(unittest.TestCase):
    def test_original_media_and_explicit_playback(self):
        local = (STICKERS / 'LocalStickers.kt').read_text()
        self.assertIn('if (Build.VERSION.SDK_INT >= 28)', local)
        self.assertIn('get(context).read(record)', local)
        self.assertIn('ImageDecoder.decodeDrawable', local)
        self.assertIn('info.isAnimated', local)
        self.assertIn('decoder.setTargetSize(plan.width, plan.height)', local)
        self.assertIn('drawable.repeatCount = 0', local)
        self.assertNotIn('.compress(', local)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertEqual(panel.count('animationControls = true'), 1)
        self.assertIn('animationControls: Boolean = false', panel)
        self.assertIn('delay(StickerAnimationPlan.MAX_PLAYBACK_MS)', panel)
        self.assertIn('LocalCollections.unlocked(context)', panel)
        view = (STICKERS / 'StickerAnimationView.kt').read_text()
        for token in ('onDetachedFromWindow', 'SequenceLockObserver(context)', 'timer.removeCallbacks(expire)',
                      'Animatable)?.stop()', 'setImageDrawable(null)', 'onWindowVisibilityChanged',
                      'if (started || !isAttachedToWindow'):
            self.assertIn(token, view)

    def test_capability_snapshot_and_actual_original_binding(self):
        provider = (STICKERS / 'StickerShareProvider.kt').read_text()
        self.assertIn('leases.issue(record, capability, uid)', provider)
        self.assertIn('leases.lookup(value, uid, recipient, false)?.record?.media', provider)
        delivery = (STICKERS / 'StickerDelivery.kt').read_text()
        self.assertIn('StickerShareProvider.preparedMedia(context, uri, target.packageName)', delivery)
        self.assertIn('prepared.animated != animated', delivery)
        self.assertIn('!latest.accepts(mime, animated)', delivery)
        self.assertIn('target.matches(latest)', delivery)
        self.assertEqual(delivery.count('.commitContent('), 1)
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        self.assertIn('StickerShareProvider.prepare(context, record, target.capability', panel)
        self.assertEqual(panel.count('manager.deliverSticker('), 1)
        self.assertNotIn('deliverNativeSticker(', panel)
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

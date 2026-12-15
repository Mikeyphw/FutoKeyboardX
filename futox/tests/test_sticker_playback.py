"""Source integration checks; real JVM and connected acceptance remain separate."""
import unittest
from pathlib import Path
ROOT = Path(__file__).resolve().parents[2]
UIX = ROOT / 'java/src/org/futo/inputmethod/latin/uix'
STICKERS = UIX / 'stickers'

class StickerPlaybackIntegrationTests(unittest.TestCase):
    def test_owner_lifecycle_and_exact_completion(self):
        panel = (UIX / 'actions/StickerAction.kt').read_text()
        activity = (STICKERS / 'StickerManagerActivity.kt').read_text()
        playback = (STICKERS / 'RememberStickerPlayback.kt').read_text()
        view = (STICKERS / 'StickerAnimationView.kt').read_text()
        self.assertIn('open.set(false); LocalStickers.playbackRequests.stopOwner(open)', panel)
        self.assertIn('if (playbackOwner != null) rememberStickerPlayback', panel)
        for method in ('onPause', 'onStop', 'onDestroy'):
            self.assertIn('LocalStickers.playbackRequests.stopOwner(this)', activity.split('override fun '+method+'()', 1)[1].split('\n', 1)[0])
        for token in ('if (request !== ticket) return', 'decoder?.cancel()', 'deadline?.cancel()', 'view?.releasePlayback()', 'boundsInWindow()', 'if (!visible) stop()', 'if (!canPlay) playback.stop()'):
            self.assertIn(token, playback)
        for token in ('registerAnimationCallback(callback)', 'unregisterAnimationCallback(it)', 'onVisibilityAggregated', 'onDetachedFromWindow', 'onDraw(canvas: Canvas)', 'setImageDrawable(null)'):
            self.assertIn(token, view)

    def test_verified_decoder_and_gate(self):
        local = (STICKERS / 'LocalStickers.kt').read_text()
        decoder = (STICKERS / 'StickerPlaybackDecoder.kt').read_text()
        self.assertIn('animationDecoder.load({ authorized() && previewAllowed(app) })', local)
        self.assertIn('get(context).read(record, permitted)', local)
        self.assertIn('drawable.repeatCount = 0', local)
        self.assertIn('playbackRequests.stopRecord(id)', local)
        self.assertIn('playbackRequests.stopAll()', local)
        self.assertIn('lane.withLock', decoder)
        self.assertIn('decode(permitted).also { guard() }', decoder)
        self.assertIn('job.ensureActive()', decoder)
        jvm = (ROOT / 'src/test/java/org/futo/inputmethod/latin/uix/stickers/StickerPlaybackTest.kt').read_text()
        standalone = (ROOT / 'futox/tests/kotlin/StickerPlaybackChecksMain.kt').read_text()
        for name in ('successorAndOwnerIsolation', 'revocationCallbackCannotConsumeSuccessor', 'decoderCancellationAndStaleReturn', 'cancellationDuringNativeDecodeRetainsLane'):
            self.assertIn('@Test fun '+name, jvm)
            self.assertIn('::'+name, standalone)

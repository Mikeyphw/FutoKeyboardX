package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerPlaybackTest {
    @Test fun successorAndOwnerIsolation() = StickerPlaybackChecks().successorAndOwnerIsolation()
    @Test fun revocationCallbackCannotConsumeSuccessor() = StickerPlaybackChecks().revocationCallbackCannotConsumeSuccessor()
    @Test fun decoderCancellationAndStaleReturn() = StickerPlaybackChecks().decoderCancellationAndStaleReturn()
    @Test fun cancellationDuringNativeDecodeRetainsLane() = StickerPlaybackChecks().cancellationDuringNativeDecodeRetainsLane()
}

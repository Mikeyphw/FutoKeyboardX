package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerTest {
    @Test fun animatedOriginalFidelity() = StickerChecks().animatedOriginalFidelity()
    @Test fun animationPreviewBounds() = StickerChecks().animationPreviewBounds()
    @Test fun allFormats() = StickerChecks().allFormats()
    @Test fun invalidContainersAndMime() = StickerChecks().invalidContainersAndMime()
    @Test fun exactBytesAndDedup() = StickerChecks().exactBytesAndDedup()
    @Test fun decoderAndSyncFailure() = StickerChecks().decoderAndSyncFailure()
    @Test fun boundedCopyAndQuotas() = StickerChecks().boundedCopyAndQuotas()
    @Test fun lockedAndRevoked() = StickerChecks().lockedAndRevoked()
    @Test fun corruptionAndAtomicDelete() = StickerChecks().corruptionAndAtomicDelete()
    @Test fun recoverStagingAndRejectSymlink() = StickerChecks().recoverStagingAndRejectSymlink()
    @Test fun concurrentDedup() = StickerChecks().concurrentDedup()
    @Test fun uncertainPublicationIsNotReplayed() = StickerChecks().uncertainPublicationIsNotReplayed()
}

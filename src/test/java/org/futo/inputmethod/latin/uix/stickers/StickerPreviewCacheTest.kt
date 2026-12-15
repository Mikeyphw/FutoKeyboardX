package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerPreviewCacheTest {
    @Test fun entryAndByteBudgets() = StickerPreviewCacheChecks().entryAndByteBudgets()
    @Test fun lruAndPreviewSizeIdentity() = StickerPreviewCacheChecks().lruAndPreviewSizeIdentity()
    @Test fun deletionAndRevocationTickets() = StickerPreviewCacheChecks().deletionAndRevocationTickets()
    @Test fun outstandingBoundAndRaces() = StickerPreviewCacheChecks().outstandingBoundAndRaces()
    @Test fun realLoaderSharesVerifiedDecode() = StickerPreviewCacheChecks().realLoaderSharesVerifiedDecode()
    @Test fun realLoaderCancellationAndInvalidation() = StickerPreviewCacheChecks().realLoaderCancellationAndInvalidation()
    @Test fun originalVerificationAndDeleteFailure() = StickerPreviewCacheChecks().originalVerificationAndDeleteFailure()
}

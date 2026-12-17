package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerImportBatchTest {
    @Test fun mixedOutcomes() = StickerImportBatchChecks().mixedOutcomes()
    @Test fun stopAfterCurrent() = StickerImportBatchChecks().stopAfterCurrent()
    @Test fun revokedBeforeStart() = StickerImportBatchChecks().revokedBeforeStart()
    @Test fun revokedDuringAttempt() = StickerImportBatchChecks().revokedDuringAttempt()
    @Test fun invalidBatchRefused() = StickerImportBatchChecks().invalidBatchRefused()
    @Test fun destinationReview() = StickerImportBatchChecks().destinationReview()
}

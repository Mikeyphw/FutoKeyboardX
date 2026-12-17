package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerSourceStagingTest {
    @Test fun exactBytesAndIndependentStaging() = StickerSourceStagingChecks.exactBytesAndIndependentStaging()
    @Test fun lateReadIsNotWritten() = StickerSourceStagingChecks.lateReadIsNotWritten()
    @Test fun oversizedSourceNeverExceedsBound() = StickerSourceStagingChecks.oversizedSourceNeverExceedsBound()
}

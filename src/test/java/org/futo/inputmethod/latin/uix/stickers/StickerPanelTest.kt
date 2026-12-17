package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerPanelTest {
    @Test fun stalePack() = StickerPanelChecks().stalePack()
    @Test fun validPackAndOtherFilters() = StickerPanelChecks().validPackAndOtherFilters()
    @Test fun packAndRecentsOrdering() = StickerPanelChecks().packAndRecentsOrdering()
    @Test fun combinedSearchAndSort() = StickerPanelChecks().combinedSearchAndSort()
    @Test fun immutableMediaAndEmptyResults() = StickerPanelChecks().immutableMediaAndEmptyResults()
}

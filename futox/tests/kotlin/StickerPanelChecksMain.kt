package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val checks = listOf(StickerPanelChecks::stalePack, StickerPanelChecks::validPackAndOtherFilters,
        StickerPanelChecks::packAndRecentsOrdering, StickerPanelChecks::combinedSearchAndSort, StickerPanelChecks::immutableMediaAndEmptyResults)
    checks.forEach { it(StickerPanelChecks()); println("PASS ${it.name}") }
    println("${checks.size} sticker panel behavior checks passed")
}

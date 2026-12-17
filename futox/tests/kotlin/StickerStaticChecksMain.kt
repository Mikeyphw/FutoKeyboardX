package org.futo.inputmethod.latin.uix.stickers

fun main() {
    val cases = listOf(StickerStaticChecks::legacyV2Migration, StickerStaticChecks::mixedPacksAndAtomicMove,
        StickerStaticChecks::favoritesRecentsAndSorting, StickerStaticChecks::managerCombinedFiltersAndStaleReferences, StickerStaticChecks::pruneAndCorruption,
        StickerStaticChecks::capabilityScopeAndExpiry, StickerStaticChecks::animatedCapabilityBoundToEditor, StickerStaticChecks::transparentOriginalFidelity,
        StickerStaticChecks::reviewedNativeStickerAdmission, StickerStaticChecks::nativeLeaseRouteAndSingleDispatch)
    cases.forEach { it(StickerStaticChecks()); println("PASS ${it.name}") }
    println("${cases.size} static sticker behavior checks passed")
}

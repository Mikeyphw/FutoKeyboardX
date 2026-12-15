package org.futo.inputmethod.latin.uix.stickers

import org.junit.Test

class StickerStaticTest {
    @Test fun legacyV2Migration() = StickerStaticChecks().legacyV2Migration()
    @Test fun mixedPacksAndAtomicMove() = StickerStaticChecks().mixedPacksAndAtomicMove()
    @Test fun favoritesRecentsAndSorting() = StickerStaticChecks().favoritesRecentsAndSorting()
    @Test fun managerCombinedFiltersAndStaleReferences() = StickerStaticChecks().managerCombinedFiltersAndStaleReferences()
    @Test fun pruneAndCorruption() = StickerStaticChecks().pruneAndCorruption()
    @Test fun animatedCapabilityBoundToEditor() = StickerStaticChecks().animatedCapabilityBoundToEditor()
    @Test fun capabilityScopeAndExpiry() = StickerStaticChecks().capabilityScopeAndExpiry()
    @Test fun reviewedNativeStickerAdmission() = StickerStaticChecks().reviewedNativeStickerAdmission()
    @Test fun nativeLeaseRouteAndSingleDispatch() = StickerStaticChecks().nativeLeaseRouteAndSingleDispatch()
    @Test fun transparentOriginalFidelity() = StickerStaticChecks().transparentOriginalFidelity()
}

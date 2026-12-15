package org.futo.inputmethod.latin.uix.collections.ui

import org.junit.Test

class CollectionContrastTest {
    @Test fun referenceAndTransparency() = CollectionContrastChecks().referenceAndTransparency()
    @Test fun adversarialLightDarkAndCustomPalettes() = CollectionContrastChecks().adversarialLightDarkAndCustomPalettes()
    @Test fun selectionRemainsReadable() = CollectionContrastChecks().selectionRemainsReadable()
    @Test fun fieldPaletteSelectionAndOutline() = CollectionContrastChecks().fieldPaletteSelectionAndOutline()
    @Test fun preserveReadableSurfacesAndRejectConflicts() = CollectionContrastChecks().preserveReadableSurfacesAndRejectConflicts()
}

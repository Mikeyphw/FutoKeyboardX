package org.futo.inputmethod.latin.uix.collections.ui

fun main() {
    listOf(CollectionContrastChecks::referenceAndTransparency,
        CollectionContrastChecks::adversarialLightDarkAndCustomPalettes, CollectionContrastChecks::selectionRemainsReadable,
        CollectionContrastChecks::fieldPaletteSelectionAndOutline, CollectionContrastChecks::preserveReadableSurfacesAndRejectConflicts).forEach {
        it(CollectionContrastChecks()); println("PASS ${it.name}")
    }
}

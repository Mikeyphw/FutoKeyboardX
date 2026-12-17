package org.futo.inputmethod.latin.uix.collections.ui

fun main() {
    val checks = listOf(CollectionGeometryChecks::extremeViewportBounds,
        CollectionGeometryChecks::fontScaleAndResizing, CollectionGeometryChecks::invalidDimensionsFailClosed)
    checks.forEach { it(CollectionGeometryChecks()); println("PASS ${it.name}") }
}

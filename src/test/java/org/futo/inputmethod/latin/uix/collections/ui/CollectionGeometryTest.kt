package org.futo.inputmethod.latin.uix.collections.ui

import org.junit.Test

class CollectionGeometryTest {
    @Test fun extremeViewportBounds() = CollectionGeometryChecks().extremeViewportBounds()
    @Test fun fontScaleAndResizing() = CollectionGeometryChecks().fontScaleAndResizing()
    @Test fun invalidDimensionsFailClosed() = CollectionGeometryChecks().invalidDimensionsFailClosed()
}

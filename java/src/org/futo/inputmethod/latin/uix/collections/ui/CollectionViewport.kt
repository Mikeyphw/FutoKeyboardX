package org.futo.inputmethod.latin.uix.collections.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity

/** Keep child composition identity stable as constraints change. */
@Composable
internal fun CollectionViewport(modifier: Modifier = Modifier.fillMaxSize(), content: @Composable (CollectionGeometry) -> Unit) {
    BoxWithConstraints(modifier) {
        content(CollectionGeometry(maxWidth.value, maxHeight.value, LocalDensity.current.fontScale))
    }
}

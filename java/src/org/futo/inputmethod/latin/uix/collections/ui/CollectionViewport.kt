package org.futo.inputmethod.latin.uix.collections.ui

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity

internal val LocalCollectionGeometry = staticCompositionLocalOf<CollectionGeometry?> { null }

/** Keep child composition identity stable as constraints change. */
@Composable
internal fun CollectionViewport(modifier: Modifier = Modifier.fillMaxSize(), content: @Composable (CollectionGeometry) -> Unit) {
    BoxWithConstraints(modifier) {
        val geometry = CollectionGeometry(maxWidth.value, maxHeight.value, LocalDensity.current.fontScale)
        CompositionLocalProvider(LocalCollectionGeometry provides geometry) { content(geometry) }
    }
}

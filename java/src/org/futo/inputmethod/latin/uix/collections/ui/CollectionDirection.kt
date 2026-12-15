package org.futo.inputmethod.latin.uix.collections.ui

import android.text.BidiFormatter
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/** Follow the active resource configuration (including the IME locale policy); never alter physical keyboard geometry. */
@Composable
internal fun CollectionLayoutDirection(content: @Composable () -> Unit) {
    val direction = if (LocalConfiguration.current.layoutDirection == View.LAYOUT_DIRECTION_RTL)
        LayoutDirection.Rtl else LayoutDirection.Ltr
    CompositionLocalProvider(LocalLayoutDirection provides direction, content = content)
}

/** Display-only isolation for dynamic fragments. Never use for query, identifiers, or insertion payloads. */
@Composable
internal fun collectionDisplayFragment(value: String): String =
    BidiFormatter.getInstance(LocalLayoutDirection.current == LayoutDirection.Rtl).unicodeWrap(value)

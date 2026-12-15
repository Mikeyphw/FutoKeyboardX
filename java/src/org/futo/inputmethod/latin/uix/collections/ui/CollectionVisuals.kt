package org.futo.inputmethod.latin.uix.collections.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal object CollectionSpacing {
    val small = 4.dp
    val medium = 8.dp
    val large = 16.dp
    val target = 48.dp
}

/** Only collection subtrees use these roles. The surrounding keyboard/settings theme is untouched. */
@Composable
internal fun CollectionVisualTheme(content: @Composable () -> Unit) {
    val original = MaterialTheme.colorScheme
    val colors = remember(original) {
        val contrast = CollectionContrast
        val raw = original.surface.toArgb()
        val opaque = raw or CollectionContrast.BLACK
        val backing = if (contrast.luminance(opaque) > 0.179) CollectionContrast.WHITE else CollectionContrast.BLACK
        val anchor = contrast.composite(raw, backing)
        val ink = contrast.foreground(original.onSurface.toArgb(), listOf(anchor))
        // Use a black/white anchor ink to guarantee a shared foreground exists across surfaces.
        val sharedInk = contrast.foreground(if (contrast.ratio(CollectionContrast.BLACK, anchor) >= 4.5) CollectionContrast.BLACK else CollectionContrast.WHITE, listOf(anchor))
        fun surface(c: Color) = Color(contrast.surface(c.toArgb(), anchor, sharedInk))
        val background = surface(original.background)
        val variant = surface(original.surfaceVariant)
        val low = surface(original.surfaceContainerLow); val normal = surface(original.surfaceContainer)
        val high = surface(original.surfaceContainerHigh); val highest = surface(original.surfaceContainerHighest)
        val lowest = surface(original.surfaceContainerLowest); val dim = surface(original.surfaceDim); val bright = surface(original.surfaceBright)
        val surfaces = listOf(Color(anchor), background, variant, low, normal, high, highest, lowest, dim, bright).map { it.toArgb() }
        fun foreground(c: Color, minimum: Double = 4.5) = Color(contrast.foreground(c.toArgb(), surfaces, minimum))
        fun container(c: Color) = Color(contrast.composite(c.toArgb(), anchor))
        fun on(c: Color, bg: Color) = Color(contrast.foreground(c.toArgb(), listOf(bg.toArgb())))
        val primary = foreground(original.primary); val secondary = foreground(original.secondary); val tertiary = foreground(original.tertiary); val error = foreground(original.error)
        val pc = container(original.primaryContainer); val sc = container(original.secondaryContainer); val tc = container(original.tertiaryContainer); val ec = container(original.errorContainer)
        val inverse = container(original.inverseSurface)
        original.copy(
            surface = Color(anchor), background = background, surfaceVariant = variant,
            surfaceContainerLow = low, surfaceContainer = normal, surfaceContainerHigh = high,
            surfaceContainerHighest = highest, surfaceContainerLowest = lowest, surfaceDim = dim, surfaceBright = bright,
            onSurface = foreground(Color(ink)), onBackground = foreground(original.onBackground), onSurfaceVariant = foreground(original.onSurfaceVariant),
            primary = primary, onPrimary = on(original.onPrimary, primary), primaryContainer = pc, onPrimaryContainer = on(original.onPrimaryContainer, pc),
            secondary = secondary, onSecondary = on(original.onSecondary, secondary), secondaryContainer = sc, onSecondaryContainer = on(original.onSecondaryContainer, sc),
            tertiary = tertiary, onTertiary = on(original.onTertiary, tertiary), tertiaryContainer = tc, onTertiaryContainer = on(original.onTertiaryContainer, tc),
            error = error, onError = on(original.onError, error), errorContainer = ec, onErrorContainer = on(original.onErrorContainer, ec),
            outline = foreground(original.outline, 3.0), outlineVariant = foreground(original.outlineVariant, 3.0),
            inverseSurface = inverse, inverseOnSurface = on(original.inverseOnSurface, inverse), inversePrimary = on(original.inversePrimary, inverse),
            surfaceTint = Color(anchor)
        )
    }
    val selection = remember(colors) {
        TextSelectionColors(handleColor = colors.primary, backgroundColor = Color(CollectionContrast.selectionBackground(
            colors.primary.copy(alpha = 0.4f).toArgb(), colors.onSurface.toArgb(), colors.surface.toArgb())))
    }
    MaterialTheme(colorScheme = colors) {
        CompositionLocalProvider(LocalTextSelectionColors provides selection) {
            Surface(color = colors.surface, contentColor = colors.onSurface, tonalElevation = 0.dp, content = content)
        }
    }
}

@Composable
internal fun CollectionOutlinedCard(modifier: Modifier = Modifier, selected: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    OutlinedCard(modifier = modifier, shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.outlinedCardColors(containerColor = scheme.surface, contentColor = scheme.onSurface),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) scheme.primary else scheme.outline), content = content)
}

@Composable
internal fun CollectionPreviewSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = colors.surfaceVariant,
        contentColor = colors.onSurfaceVariant, border = BorderStroke(1.dp, colors.outline), content = content)
}

/** Selection has a visible check mark as well as semantic state; disabled chips keep a distinct dash. */
@Composable
internal fun CollectionFilterChip(selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, label: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val bg = if (selected && enabled) colors.secondaryContainer else colors.surface
    val fg = if (selected && enabled) colors.onSecondaryContainer else colors.onSurface
    val border = if (selected) colors.primary else colors.outline
    val geometry = LocalCollectionGeometry.current
    val limit = geometry?.let { (it.width - 2 * it.spacing).coerceIn(0f, 320f) } ?: 320f
    Surface(modifier = Modifier.widthIn(max = limit.dp), shape = MaterialTheme.shapes.small, color = bg, contentColor = fg,
        border = BorderStroke(if (selected) 2.dp else 1.dp, border)) {
        Row(Modifier.heightIn(min = CollectionSpacing.target).selectable(selected, enabled = enabled, role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = CollectionSpacing.medium, vertical = CollectionSpacing.small),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(CollectionSpacing.small)) {
            if (selected) Text("✓", Modifier.clearAndSetSemantics { })
            if (!enabled) Text("—", Modifier.clearAndSetSemantics { })
            Box(Modifier.weight(1f, fill = false)) { ProvideTextStyle(MaterialTheme.typography.labelLarge, content = label) }
        }
    }
}

@Composable
internal fun CollectionHeading(label: String, modifier: Modifier = Modifier) {
    Text(label, modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

package org.futo.inputmethod.latin.uix.collections.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LocalContentColor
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
import androidx.compose.ui.semantics.selected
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
internal fun CollectionFilterChip(selected: Boolean, onClick: () -> Unit, enabled: Boolean = true,
                                  modifier: Modifier = Modifier, label: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val checked = selected
    val bg = if (selected && enabled) colors.secondaryContainer else colors.surface
    val fg = if (selected && enabled) colors.onSecondaryContainer else colors.onSurface
    val border = Color(CollectionContrast.foreground((if (selected) colors.primary else colors.outline).toArgb(), listOf(bg.toArgb()), 3.0))
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val geometry = LocalCollectionGeometry.current
    val limit = geometry?.let { (it.width - 2 * it.spacing).coerceIn(0f, 320f) } ?: 320f
    Surface(modifier = Modifier.widthIn(max = limit.dp), shape = MaterialTheme.shapes.small, color = bg, contentColor = fg,
        border = BorderStroke(if (selected) 2.dp else 1.dp, border)) {
        Row(Modifier.heightIn(min = CollectionSpacing.target).collectionControlState(enabled, pressed).then(modifier).semantics { this.selected = checked }.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, interactionSource = interaction, indication = androidx.compose.foundation.LocalIndication.current, onValueChange = { onClick() })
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


/** Draw on the actual action, not its ancestor: adjacent black/white strokes remain visible
 * on arbitrary fills. Disabled uses a dashed outline, pressed a thin outline, focus a thick one.
 * No additional focus target or click handler is introduced. */
@Composable
internal fun Modifier.collectionControlState(enabled: Boolean = true, pressed: Boolean = false, showFocus: Boolean = true): Modifier {
    var focused by remember { mutableStateOf(false) }
    return this.onFocusChanged { focused = it.isFocused }.drawWithContent {
        drawContent()
        if (!enabled || (showFocus && focused) || pressed) {
            val stroke = (if (enabled && focused && showFocus) 2.dp else 1.dp).toPx()
            val dash = if (!enabled) PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())) else null
            for ((index, color) in listOf(Color.Black, Color.White).withIndex()) {
                val inset = (index + 0.5f) * stroke
                if (size.width > 2 * inset && size.height > 2 * inset) {
                    drawRoundRect(color, Offset(inset, inset), Size(size.width - 2 * inset, size.height - 2 * inset),
                        CornerRadius(6.dp.toPx()), style = Stroke(stroke, pathEffect = dash))
                }
            }
        }
    }
}

private enum class CollectionButtonStyle { Filled, Outlined, Text }

@Composable
private fun CollectionButtonImpl(style: CollectionButtonStyle, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, content: @Composable RowScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val target = modifier.sizeIn(minWidth = CollectionSpacing.target, minHeight = CollectionSpacing.target).collectionControlState(enabled, pressed)
    val filled = style == CollectionButtonStyle.Filled
    val palette = ButtonDefaults.buttonColors(containerColor = if (filled) colors.primary else Color.Transparent,
        contentColor = if (filled) colors.onPrimary else colors.primary,
        disabledContainerColor = if (filled) colors.surface else Color.Transparent, disabledContentColor = colors.onSurface)
    when (style) {
        CollectionButtonStyle.Filled -> Button(onClick, target, enabled, shape = MaterialTheme.shapes.small, colors = palette,
            interactionSource = interaction, content = content)
        CollectionButtonStyle.Outlined -> OutlinedButton(onClick, target, enabled, shape = MaterialTheme.shapes.small, colors = palette,
            border = BorderStroke(1.dp, colors.outline), interactionSource = interaction, content = content)
        CollectionButtonStyle.Text -> TextButton(onClick, target, enabled, shape = MaterialTheme.shapes.small, colors = palette,
            interactionSource = interaction, content = content)
    }
}

@Composable
internal fun CollectionButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    CollectionButtonImpl(CollectionButtonStyle.Filled, onClick, modifier, enabled, content)

@Composable
internal fun CollectionOutlinedButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    CollectionButtonImpl(CollectionButtonStyle.Outlined, onClick, modifier, enabled, content)

@Composable
internal fun CollectionTextButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit) =
    CollectionButtonImpl(CollectionButtonStyle.Text, onClick, modifier, enabled, content)

@Composable
internal fun CollectionIconButton(onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val ink = LocalContentColor.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    IconButton(onClick, modifier.sizeIn(minWidth = CollectionSpacing.target, minHeight = CollectionSpacing.target).collectionControlState(enabled, pressed),
        enabled, colors = IconButtonDefaults.iconButtonColors(contentColor = ink, disabledContentColor = ink),
        interactionSource = interaction, content = content)
}

@Composable
internal fun CollectionIconToggleButton(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    IconToggleButton(checked, onCheckedChange, modifier.sizeIn(minWidth = CollectionSpacing.target, minHeight = CollectionSpacing.target).collectionControlState(enabled, pressed),
        enabled, colors = IconButtonDefaults.iconToggleButtonColors(contentColor = colors.onSurface, checkedContentColor = colors.onSecondaryContainer,
            checkedContainerColor = colors.secondaryContainer, disabledContentColor = colors.onSurface), interactionSource = interaction, content = content)
}

@Composable
internal fun CollectionCheckbox(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Checkbox(checked, onCheckedChange, modifier.sizeIn(minWidth = CollectionSpacing.target, minHeight = CollectionSpacing.target).collectionControlState(enabled, pressed), enabled,
        colors = CheckboxDefaults.colors(checkedColor = colors.primary, uncheckedColor = colors.outline, checkmarkColor = colors.onPrimary,
            disabledCheckedColor = colors.primary, disabledUncheckedColor = colors.outline), interactionSource = interaction)
}

@Composable
internal fun CollectionDropdownMenuItem(text: @Composable () -> Unit, onClick: () -> Unit, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    DropdownMenuItem(text = text, onClick = onClick, enabled = enabled,
        modifier = Modifier.heightIn(min = CollectionSpacing.target).collectionControlState(enabled, pressed),
        colors = MenuDefaults.itemColors(textColor = colors.onSurface, disabledTextColor = colors.onSurface),
        interactionSource = interaction)
}

/** Keep selection colors bound to the field's actual fill, not the outer card or dialog. */
@Composable
internal fun CollectionOutlinedTextField(value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, singleLine: Boolean = false, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    label: @Composable (() -> Unit)? = null, leadingIcon: @Composable (() -> Unit)? = null, trailingIcon: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null, isError: Boolean = false, keyboardOptions: KeyboardOptions = KeyboardOptions.Default) {
    val scheme = MaterialTheme.colorScheme
    val palette = remember(scheme) { CollectionContrast.fieldPalette(scheme.surface.toArgb(), scheme.onSurface.toArgb(),
        scheme.primary.copy(alpha = 0.4f).toArgb(), scheme.primary.toArgb(), scheme.surface.toArgb()) }
    val fill = Color(palette.background); val ink = Color(palette.ink)
    val outline = Color(palette.outline)
    val errorInk = Color(CollectionContrast.foreground(scheme.error.toArgb(), listOf(palette.background)))
    val selection = TextSelectionColors(outline, Color(palette.selection))
    OutlinedTextField(value, onValueChange, modifier.collectionControlState(enabled, showFocus = false), enabled = enabled,
        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content),
        singleLine = singleLine, minLines = minLines, maxLines = maxLines, label = label, leadingIcon = leadingIcon, trailingIcon = trailingIcon,
        supportingText = supportingText, isError = isError, keyboardOptions = keyboardOptions, shape = MaterialTheme.shapes.small,
        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = ink, unfocusedTextColor = ink, disabledTextColor = ink, errorTextColor = ink,
            focusedContainerColor = fill, unfocusedContainerColor = fill, disabledContainerColor = fill, errorContainerColor = fill,
            cursorColor = outline, errorCursorColor = errorInk, selectionColors = selection, focusedBorderColor = outline,
            unfocusedBorderColor = Color(CollectionContrast.foreground(scheme.outline.toArgb(), listOf(palette.background), 3.0)),
            disabledBorderColor = outline, errorBorderColor = errorInk,
            focusedLabelColor = scheme.onSurface, unfocusedLabelColor = scheme.onSurface, disabledLabelColor = scheme.onSurface, errorLabelColor = scheme.error,
            focusedLeadingIconColor = ink, unfocusedLeadingIconColor = ink, disabledLeadingIconColor = ink, errorLeadingIconColor = errorInk,
            focusedTrailingIconColor = ink, unfocusedTrailingIconColor = ink, disabledTrailingIconColor = ink, errorTrailingIconColor = errorInk,
            focusedSupportingTextColor = scheme.onSurface, unfocusedSupportingTextColor = scheme.onSurface, disabledSupportingTextColor = scheme.onSurface,
            errorSupportingTextColor = scheme.error))
}

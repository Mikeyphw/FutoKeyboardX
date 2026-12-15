package org.futo.inputmethod.latin.uix.collections.ui

import kotlin.math.pow
import kotlin.math.roundToInt

/** sRGB contrast math, independent of Android. All returned colors are opaque. */
internal object CollectionContrast {
    const val BLACK = -16777216
    const val WHITE = -1
    private fun channel(c: Int, shift: Int) = (c ushr shift) and 255
    fun composite(fg: Int, bg: Int): Int {
        require(channel(bg, 24) == 255)
        val a = channel(fg, 24) / 255.0
        fun mix(shift: Int) = (channel(fg, shift) * a + channel(bg, shift) * (1 - a)).roundToInt()
        return BLACK or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
    fun luminance(c: Int): Double {
        require(channel(c, 24) == 255)
        fun linear(shift: Int): Double {
            val s = channel(c, shift) / 255.0
            return if (s <= 0.04045) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }
    fun ratio(fg: Int, bg: Int): Double {
        val a = luminance(composite(fg, bg)); val b = luminance(bg)
        return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
    }
    fun foreground(preferred: Int, backgrounds: List<Int>, minimum: Double = 4.5): Int {
        require(backgrounds.isNotEmpty() && minimum in 1.0..21.0)
        val candidate = composite(preferred, backgrounds.first())
        if (backgrounds.all { ratio(candidate, it) >= minimum }) return candidate
        val fallback = listOf(BLACK, WHITE).maxBy { color -> backgrounds.minOf { ratio(color, it) } }
        require(backgrounds.all { ratio(fallback, it) >= minimum })
        return fallback
    }
    /** Keep selected text readable. Prefer a visibly different highlight when feasible. */
    fun selectionBackground(preferred: Int, text: Int, background: Int): Int {
        val candidate = composite(preferred, background)
        if (ratio(text, candidate) >= 4.5 && ratio(candidate, background) >= 3.0) return candidate
        val shades = (0..255).map { BLACK or (it shl 16) or (it shl 8) or it }
        val readable = (listOf(candidate, background) + shades).filter { ratio(text, it) >= 4.5 }
        // Some mid-tone foreground/background combinations cannot satisfy both criteria.
        // Prioritize text readability rather than making the selected text disappear.
        return readable.maxByOrNull { ratio(it, background) } ?: background
    }
    data class FieldPalette(val background: Int, val ink: Int, val selection: Int, val outline: Int)

    /** A field owns its actual opaque fill. Retain readable colors if selection also works;
     * otherwise use a neutral fill/ink pair rather than allowing invisible selected text. */
    fun fieldPalette(preferredBackground: Int, preferredInk: Int, preferredSelection: Int, preferredOutline: Int, backing: Int): FieldPalette {
        val background = composite(preferredBackground, backing)
        fun candidate(bg: Int, requestedInk: Int): FieldPalette? {
            val ink = foreground(requestedInk, listOf(bg))
            val selection = selectionBackground(preferredSelection, ink, bg)
            if (ratio(ink, selection) < 4.5 || ratio(selection, bg) < 3.0) return null
            return FieldPalette(bg, ink, selection, foreground(preferredOutline, listOf(bg), 3.0))
        }
        candidate(background, preferredInk)?.let { return it }
        val neutralInk = foreground(BLACK, listOf(background))
        candidate(background, neutralInk)?.let { return it }
        val neutralBackground = if (neutralInk == BLACK) WHITE else BLACK
        return checkNotNull(candidate(neutralBackground, neutralInk))
    }

    /** Normalize opposing surfaces only when they cannot share the anchor's readable ink. */
    fun surface(preferred: Int, anchor: Int, ink: Int): Int {
        val opaque = composite(preferred, anchor)
        return if (ratio(ink, opaque) >= 4.5) opaque else anchor
    }
}

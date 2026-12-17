package org.futo.inputmethod.latin.uix.collections.ui

import kotlin.random.Random

internal class CollectionContrastChecks {
    private val c = CollectionContrast
    fun referenceAndTransparency() {
        check(c.ratio(c.BLACK, c.WHITE) == 21.0)
        check(c.ratio(c.WHITE, c.WHITE) == 1.0)
        check(c.composite(0x80ffffff.toInt(), c.BLACK) == 0xff808080.toInt())
        check(c.composite(0x0000ff00, c.WHITE) == c.WHITE)
        check(c.foreground(0xff111111.toInt(), listOf(c.WHITE)) == 0xff111111.toInt())
        check(c.foreground(c.WHITE, listOf(c.WHITE)) == c.BLACK)
        check(runCatching { c.composite(c.BLACK, 0) }.isFailure)
        check(runCatching { c.foreground(c.BLACK, emptyList()) }.isFailure)
        check(runCatching { c.foreground(c.BLACK, listOf(c.BLACK, c.WHITE)) }.isFailure)
    }
    fun adversarialLightDarkAndCustomPalettes() {
        val random = Random(11403)
        repeat(2000) {
            val anchor = random.nextInt() or c.BLACK
            val ink = c.foreground(c.BLACK, listOf(anchor))
            val backgrounds = listOf(anchor) + List(8) { c.surface(random.nextInt(), anchor, ink) }
            for (minimum in listOf(4.5, 3.0)) {
                val actual = c.foreground(random.nextInt(), backgrounds, minimum)
                check(backgrounds.all { c.ratio(actual, it) >= minimum })
                check(actual ushr 24 == 255)
            }
            val container = c.composite(random.nextInt(), anchor)
            check(c.ratio(c.foreground(random.nextInt(), listOf(container)), container) >= 4.5)
        }
    }
    fun selectionRemainsReadable() {
        for ((text, bg) in listOf(c.BLACK to c.WHITE, c.WHITE to c.BLACK, c.BLACK to 0xff808080.toInt())) {
            val selected = c.selectionBackground(text, text, bg)
            check(c.ratio(text, selected) >= 4.5)
            check(c.ratio(selected, bg) >= 3.0)
        }
        // This mid-dark background cannot reach both ratios with fixed white ink.
        val midDark = 0xff404040.toInt()
        val fallback = c.selectionBackground(c.WHITE, c.WHITE, midDark)
        check(c.ratio(c.WHITE, fallback) >= 4.5)
        check(c.ratio(fallback, midDark) > 1.0)
        check(c.ratio(fallback, midDark) < 3.0)
        val bg = 0xff101010.toInt()
        val text = c.foreground(0xff888888.toInt(), listOf(bg))
        check(c.ratio(text, c.selectionBackground(0x880000ff.toInt(), text, bg)) >= 4.5)
    }
    fun fieldPaletteSelectionAndOutline() {
        val gray = 0xff808080.toInt()
        val preserved = c.fieldPalette(c.WHITE, c.BLACK, gray, c.BLACK, c.WHITE)
        check(preserved == CollectionContrast.FieldPalette(c.WHITE, c.BLACK, gray, c.BLACK))
        val difficult = c.fieldPalette(0xff404040.toInt(), c.WHITE, c.WHITE, c.WHITE, c.BLACK)
        check(c.ratio(difficult.ink, difficult.background) >= 4.5)
        check(c.ratio(difficult.ink, difficult.selection) >= 4.5)
        check(c.ratio(difficult.selection, difficult.background) >= 3.0)
        val random = Random(11404)
        repeat(2000) {
            val backing = random.nextInt() or c.BLACK
            val palette = c.fieldPalette(random.nextInt(), random.nextInt(), random.nextInt(), random.nextInt(), backing)
            check(listOf(palette.background, palette.ink, palette.selection, palette.outline).all { it ushr 24 == 255 })
            check(c.ratio(palette.ink, palette.background) >= 4.5)
            check(c.ratio(palette.ink, palette.selection) >= 4.5)
            check(c.ratio(palette.selection, palette.background) >= 3.0)
            check(c.ratio(palette.outline, palette.background) >= 3.0)
        }
        check(runCatching { c.fieldPalette(c.WHITE, c.BLACK, gray, c.BLACK, 0) }.isFailure)
    }
    fun preserveReadableSurfacesAndRejectConflicts() {
        val dark = 0xff202020.toInt()
        check(c.surface(dark, c.BLACK, c.WHITE) == dark)
        check(c.surface(c.WHITE, c.BLACK, c.WHITE) == c.BLACK)
        val light = 0xffeeeeee.toInt()
        check(c.surface(light, c.WHITE, c.BLACK) == light)
        check(c.surface(c.BLACK, c.WHITE, c.BLACK) == c.WHITE)
    }
}

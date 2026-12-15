package org.futo.inputmethod.latin.uix.collections.ui

/** Geometry uses measured available dp, not orientation or nominal display dimensions. */
internal class CollectionGeometry(width: Float, height: Float, fontScale: Float) {
    val width = extent(width)
    val height = extent(height)
    val scale = if (fontScale.isFinite() && fontScale > 0f) fontScale else 1f
    val compact = this.width < 320f || this.height < 360f || scale >= 1.5f
    val spacing = minOf(if (compact) 4f else 8f, this.width / 8f, this.height / 8f)
    val headingLimit = this.height * 0.4f
    val searchLimit = this.height * 0.6f

    /** Reserve a trailing action at normal widths; otherwise let it wrap beneath the field. */
    fun searchFieldWidth(available: Float): Float {
        val actual = minOf(width, extent(available))
        return if (actual < 280f || scale >= 1.5f) actual else (actual - 48f).coerceAtLeast(0f)
    }

    fun gridCell(base: Float): Float = maxOf(1f, minOf(maxOf(1f, width), extent(base) * maxOf(1f, scale)))
    fun previewEdge(maximum: Float, availableWidth: Float = width): Float =
        minOf(width, height, extent(maximum), extent(availableWidth))

    private fun extent(value: Float): Float = if (value.isFinite()) value.coerceAtLeast(0f) else 0f
}

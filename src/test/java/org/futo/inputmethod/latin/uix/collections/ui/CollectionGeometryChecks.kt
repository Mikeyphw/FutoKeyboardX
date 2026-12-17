package org.futo.inputmethod.latin.uix.collections.ui

internal class CollectionGeometryChecks {
    fun extremeViewportBounds() {
        for (w in listOf(0f, 1f, 32f, 95f, 96f, 320f, 900f)) {
            for (h in listOf(0f, 1f, 32f, 95f, 96f, 360f, 900f)) {
                val g = CollectionGeometry(w, h, 4f)
                check(g.previewEdge(220f) == minOf(w, h, 220f))
                check(g.previewEdge(220f, 18f) == minOf(w, h, 220f, 18f))
                check(g.gridCell(104f) in 1f..maxOf(1f, w))
                check(g.headingLimit + g.searchLimit <= h + 0.001f)
                check(g.spacing * 8f <= minOf(w, h))
            }
        }
    }

    fun fontScaleAndResizing() {
        val regular = CollectionGeometry(1000f, 700f, 1f)
        val large = CollectionGeometry(1000f, 700f, 3f)
        val larger = CollectionGeometry(1000f, 700f, 4f)
        check(!regular.compact && large.compact && larger.compact)
        check(regular.gridCell(104f) == 104f)
        check(regular.searchFieldWidth(320f) == 272f)
        check(regular.searchFieldWidth(100f) == 100f)
        check(larger.searchFieldWidth(320f) == 320f)
        check(regular.searchFieldWidth(Float.NaN) == 0f)
        check(large.gridCell(104f) == 312f)
        check(larger.gridCell(104f) == 416f)
        check(CollectionGeometry(280f, 700f, 1f).compact)
        check(CollectionGeometry(700f, 280f, 1f).compact)
        check(CollectionGeometry(700f, 280f, 1f).previewEdge(360f) == 280f)
    }

    fun invalidDimensionsFailClosed() {
        for (v in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f)) {
            val g = CollectionGeometry(v, v, v)
            check(g.previewEdge(220f) == 0f)
            check(g.gridCell(104f) == 1f)
            check(g.spacing == 0f && g.searchLimit == 0f && g.headingLimit == 0f)
            check(g.scale == 1f)
        }
        val g = CollectionGeometry(200f, 200f, 1f)
        check(g.previewEdge(-1f) == 0f)
        check(g.previewEdge(200f, Float.NaN) == 0f)
    }
}

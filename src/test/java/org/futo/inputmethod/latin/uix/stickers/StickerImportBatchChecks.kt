package org.futo.inputmethod.latin.uix.stickers

internal class StickerImportBatchChecks {
    fun mixedOutcomes() {
        val seen = mutableListOf<Int>()
        val snapshots = mutableListOf<StickerImportProgress>()
        val result = runStickerImportBatch(listOf(1, 2, 3, 4), { true }, { source ->
            seen += source
            when (source) {
                2 -> true
                3 -> error("uncertain publication")
                else -> false
            }
        }, snapshots::add)
        check(seen == listOf(1, 2, 3, 4))
        check(result == StickerImportProgress(4, imported = 2, duplicates = 1, unconfirmed = 1))
        check(snapshots.map { it.processed } == listOf(1, 2, 3, 4))
        check(result.remaining == 0)
    }

    fun stopAfterCurrent() {
        var running = true
        val seen = mutableListOf<Int>()
        val result = runStickerImportBatch(listOf(1, 2, 3), { running }, {
            seen += it
            running = false
            false
        }, {})
        check(seen == listOf(1))
        check(result == StickerImportProgress(3, imported = 1))
        check(result.remaining == 2)
    }

    fun revokedBeforeStart() {
        val result = runStickerImportBatch(listOf(1, 2), { false }, { error("source opened") }, { error("unexpected progress") })
        check(result.remaining == 2 && result.processed == 0)
    }

    fun revokedDuringAttempt() {
        var authorized = true
        val seen = mutableListOf<Int>()
        val result = runStickerImportBatch(listOf(1, 2), { authorized }, {
            seen += it
            authorized = false
            error("revoked after publication")
        }, {})
        check(seen == listOf(1))
        check(result == StickerImportProgress(2, unconfirmed = 1))
        check(result.remaining == 1)
    }

    fun invalidBatchRefused() {
        for (sources in listOf(emptyList(), listOf(1, 1), (1..17).toList())) {
            check(runCatching { runStickerImportBatch(sources, { true }, { error("source opened") }, {}) }.exceptionOrNull() is IllegalArgumentException)
        }
        check(runCatching { StickerImportProgress(1, imported = 2) }.isFailure)
        check(runCatching { StickerImportProgress(1, duplicates = -1) }.isFailure)
    }

    fun destinationReview() {
        val packs = listOf(StickerImportDestination("a", "A"), StickerImportDestination("b", "B"))
        val existing = StickerImportScreenState.Review.create(2, packs, "a")
        check(existing.destination == "a" && !existing.mustChoose)
        val missing = StickerImportScreenState.Review.create(2, packs, "deleted")
        check(missing.destination == null && missing.mustChoose)
        check(missing.choose(null).let { it.destination == null && !it.mustChoose })
        check(missing.choose("b").let { it.destination == "b" && !it.mustChoose })
        check(runCatching { missing.choose("deleted") }.isFailure)
        check(StickerImportScreenState.Review.create(1, packs, null).let { it.destination == null && !it.mustChoose })
    }
}

package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.CollectionEntry
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.SequenceRecord
import org.futo.inputmethod.latin.uix.collections.StickerDetails
import org.futo.inputmethod.latin.uix.collections.StickerShelf

internal class BackupPresentationChecks {
    private val a = StickerRecord("a".repeat(64), 100, StickerMediaInfo(StickerFormat.PNG, 1, 1))
    private val b = StickerRecord("b".repeat(64), 200, StickerMediaInfo(StickerFormat.GIF, 1, 1, 2))
    private val c = "c".repeat(64)
    private val seq = SequenceRecord("s1", "test", "🙂")
    private fun pack(id: String, vararg entries: CollectionEntry) = KeyboardCollection(id, id, entries.toList())
    private fun ref(id: String) = CollectionEntry(CollectionKind.STICKER, id)

    fun emptyInventory() {
        val summary = BackupInventory(SequenceLibrary(), emptyList()).summary
        check(summary == BackupSummary(0, 0, 0, 0L, 0, 0, 0))
        check(summary.byteFraction == 0f && summary.itemFraction == 0f)
    }

    fun missingReferencesAndUniqueMedia() {
        val lib = SequenceLibrary(listOf(pack("p1", ref(a.id), ref(c), seq.entry), pack("p2", ref(a.id),
            CollectionEntry(CollectionKind.EMOJI_SEQUENCE, "missing"))), listOf(seq), stickers = StickerShelf(
            mapOf(c to StickerDetails(label = "missing")), listOf(c, a.id)))
        val summary = BackupInventory(lib, listOf(a, b)).summary
        check(summary == BackupSummary(2, 1, 2, 300, 2, 1, 1))
    }

    fun reviewDeduplicatesExisting() {
        val local = BackupInventory(SequenceLibrary(listOf(pack("p1", ref(a.id))), listOf(seq)), listOf(a))
        val incoming = BackupInventory(SequenceLibrary(listOf(pack("p1", ref(a.id)), pack("p2", ref(b.id))), listOf(seq)), listOf(a, b))
        val review = local.review(incoming)
        check(review.newStickers == 1 && review.existingStickers == 1 && review.newBytes == 200L)
        check(review.newPacks == 1 && review.newSequences == 0 && review.incoming.bytes == 300L)
        val repeat = incoming.review(incoming)
        check(repeat.newStickers == 0 && repeat.existingStickers == 2 && repeat.newBytes == 0L)
    }

    fun staleReviewDetection() {
        val original = BackupInventory(SequenceLibrary(sequences = listOf(seq)), listOf(a, b))
        check(original.matches(original.copy(records = listOf(b, a))))
        check(!original.matches(original.copy(records = listOf(a))))
        check(!original.matches(original.copy(records = listOf(a.copy(size = 101), b))))
        check(!original.matches(original.copy(library = original.library.copy(sequences = listOf(seq.copy(label = "new"))))))
        check(!original.matches(original.copy(library = original.library.copy(stickers = StickerShelf(mapOf(a.id to StickerDetails(favorite = true)))))))
    }

    fun capacityAndTransfer() {
        val full = BackupSummary(0, 0, StickerLimits.MAX_ITEMS, StickerLimits.MAX_LIBRARY_BYTES, 0, 0, 0)
        check(full.byteFraction == 1f && full.itemFraction == 1f)
        check(full.copy(bytes = Long.MAX_VALUE, stickers = Int.MAX_VALUE).byteFraction == 1f)
        check(BackupTransfer(0, 100).fraction == 0f && BackupTransfer(50, 100).fraction == 0.5f && BackupTransfer(100, 100).fraction == 1f)
        check(runCatching { BackupTransfer(101, 100) }.isFailure)
        check(runCatching { BackupTransfer(0, 0) }.isFailure)
        check(runCatching { BackupTransfer(-1, 100) }.isFailure)
    }
}

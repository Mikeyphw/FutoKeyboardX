package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary

/** Counts are about immutable originals, not total app storage or free disk space. */
internal data class BackupInventory(
    val library: SequenceLibrary,
    val records: List<StickerRecord>
) {
    val summary: BackupSummary get() {
        val stickers = records.map { it.id }.toSet()
        val sequences = library.sequences.map { it.id }.toSet()
        return BackupSummary(library.collections.size, sequences.size, stickers.size,
            records.sumOf { it.size }, library.collections.sumOf { pack -> pack.entries.count {
                when (it.kind) {
                    CollectionKind.STICKER -> it.id !in stickers
                    CollectionKind.EMOJI_SEQUENCE -> it.id !in sequences
                }
            } }, library.stickers.details.keys.count { it !in stickers }, library.stickers.recents.count { it !in stickers })
    }

    /** The preview must not authorize a different local library after concurrent changes. */
    fun matches(current: BackupInventory): Boolean =
        library == current.library && records.toSet() == current.records.toSet()

    fun review(incoming: BackupInventory): BackupReview {
        val ids = records.map { it.id }.toSet()
        val added = incoming.records.filter { it.id !in ids }
        val packs = library.collections.map { it.id }.toSet()
        val sequences = library.sequences.map { it.id }.toSet()
        return BackupReview(incoming.summary, added.size, incoming.records.size - added.size,
            added.sumOf { it.size }, incoming.library.collections.count { it.id !in packs },
            incoming.library.sequences.count { it.id !in sequences })
    }
}

internal data class BackupSummary(val packs: Int, val sequences: Int, val stickers: Int, val bytes: Long,
                                  val danglingEntries: Int, val danglingDetails: Int, val danglingRecents: Int) {
    val byteFraction: Float get() = (bytes.toDouble() / StickerLimits.MAX_LIBRARY_BYTES).coerceIn(0.0, 1.0).toFloat()
    val itemFraction: Float get() = (stickers.toFloat() / StickerLimits.MAX_ITEMS).coerceIn(0f, 1f)
}

internal data class BackupReview(val incoming: BackupSummary, val newStickers: Int, val existingStickers: Int,
                                 val newBytes: Long, val newPacks: Int, val newSequences: Int)

internal enum class BackupPhase { OVERVIEW, STAGING_EXPORT, WRITING_EXPORT, VERIFYING, RESTORING, CLEANING, DISCARDING }
internal data class BackupTransfer(val written: Long, val total: Long) {
    init { require(total > 0 && written in 0..total) }
    val fraction: Float get() = (written.toDouble() / total).toFloat()
}

package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.StickerDetails
import java.util.Locale

/** Presentation only: every row is an existing immutable media record. */
enum class StickerFilter { ALL, FAVORITES, RECENT, COLLECTION }
enum class StickerSort { DEFAULT, NAME, SIZE, FORMAT }

data class StickerCatalog(val records: List<StickerRecord>, val library: SequenceLibrary) {
    fun details(id: String): StickerDetails = library.stickers.details[id] ?: StickerDetails()

    fun query(filter: StickerFilter = StickerFilter.ALL, collection: String? = null,
              search: String = "", sort: StickerSort = StickerSort.DEFAULT): List<StickerRecord> {
        val byId = records.associateBy { it.id }
        val rows = when (filter) {
            StickerFilter.ALL -> records
            StickerFilter.FAVORITES -> records.filter { details(it.id).favorite }
            StickerFilter.RECENT -> library.stickers.recents.mapNotNull(byId::get)
            StickerFilter.COLLECTION -> library.collections.firstOrNull { it.id == collection }?.entries.orEmpty()
                .filter { it.kind == CollectionKind.STICKER }.mapNotNull { byId[it.id] }
        }
        val needle = search.trim().lowercase(Locale.ROOT)
        val groups = library.collections.flatMap { group -> group.entries.filter { it.kind == CollectionKind.STICKER }.map { it.id to group.name } }
            .groupBy({ it.first }, { it.second })
        val filtered = if (needle.isEmpty()) rows else rows.filter { record ->
            (listOf(details(record.id).label, record.media.format.name, record.media.format.mime,
                "${record.media.width}x${record.media.height}") + details(record.id).tags + groups[record.id].orEmpty()).any { it.lowercase(Locale.ROOT).contains(needle) }
        }
        return when (sort) {
            StickerSort.DEFAULT -> filtered
            StickerSort.NAME -> filtered.sortedWith(compareBy<StickerRecord> { details(it.id).label.lowercase(Locale.ROOT) }.thenBy { it.id })
            StickerSort.SIZE -> filtered.sortedWith(compareBy<StickerRecord> { it.size }.thenBy { it.id })
            StickerSort.FORMAT -> filtered.sortedWith(compareBy<StickerRecord> { it.media.format.name }.thenBy { it.id })
        }
    }
}

package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.StickerDetails
import java.util.Locale

/** Presentation only: every row is an existing immutable media record. */
enum class StickerFilter { ALL, FAVORITES, RECENT, COLLECTION }
enum class StickerSort { DEFAULT, NAME, SIZE, FORMAT }

data class StickerCatalog(val records: List<StickerRecord>, val library: SequenceLibrary) {
    private val byId = records.associateBy { it.id }
    private val emptyDetails = StickerDetails()
    private val normalizedLabels by lazy { records.associate { it.id to details(it.id).label.lowercase(Locale.ROOT) } }
    fun details(id: String): StickerDetails = library.stickers.details[id] ?: emptyDetails

    fun query(filter: StickerFilter = StickerFilter.ALL, collection: String? = null,
              search: String = "", sort: StickerSort = StickerSort.DEFAULT): List<StickerRecord> {
        val rows = when (filter) {
            StickerFilter.ALL -> records
            StickerFilter.FAVORITES -> records.filter { details(it.id).favorite }
            StickerFilter.RECENT -> library.stickers.recents.mapNotNull(byId::get)
            StickerFilter.COLLECTION -> library.collections.firstOrNull { it.id == collection }?.entries.orEmpty()
                .filter { it.kind == CollectionKind.STICKER }.mapNotNull { byId[it.id] }
        }
        val needle = search.trim().lowercase(Locale.ROOT)
        // For an empty search, do not traverse collection memberships. For a nonempty
        // search, retain only matching, live IDs rather than materializing all group names.
        val filtered = if (needle.isEmpty()) rows else {
            val groupMatches = mutableSetOf<String>()
            library.collections.forEach { group ->
                if (group.name.lowercase(Locale.ROOT).contains(needle)) group.entries.forEach { entry ->
                    if (entry.kind == CollectionKind.STICKER && entry.id in byId) groupMatches.add(entry.id)
                }
            }
            rows.filter { record -> record.id in groupMatches || normalizedLabels.getValue(record.id).contains(needle) ||
                (listOf(record.media.format.name, record.media.format.mime, "${record.media.width}x${record.media.height}") +
                    details(record.id).tags).any { it.lowercase(Locale.ROOT).contains(needle) }
            }
        }
        return when (sort) {
            StickerSort.DEFAULT -> filtered
            StickerSort.NAME -> filtered.sortedWith(compareBy<StickerRecord> { normalizedLabels.getValue(it.id) }.thenBy { it.id })
            StickerSort.SIZE -> filtered.sortedWith(compareBy<StickerRecord> { it.size }.thenBy { it.id })
            StickerSort.FORMAT -> filtered.sortedWith(compareBy<StickerRecord> { it.media.format.name }.thenBy { it.id })
        }
    }
}

package org.futo.inputmethod.latin.uix.stickers

import org.futo.inputmethod.latin.uix.collections.CollectionEntry
import org.futo.inputmethod.latin.uix.collections.CollectionKind
import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.StickerDetails
import org.futo.inputmethod.latin.uix.collections.StickerShelf

class StickerPanelChecks {
    private val a = StickerRecord("a".repeat(64), 100, StickerMediaInfo(StickerFormat.PNG, 32, 32))
    private val b = StickerRecord("b".repeat(64), 200, StickerMediaInfo(StickerFormat.GIF, 64, 64, 2))
    private val missing = "c".repeat(64)
    private val pack = KeyboardCollection("pack", "Animals", listOf(b, a).map { CollectionEntry(CollectionKind.STICKER, it.id) })
    private val catalog = StickerCatalog(listOf(a, b), SequenceLibrary(collections = listOf(pack),
        stickers = StickerShelf(mapOf(a.id to StickerDetails("Cat", true, listOf("pet")), b.id to StickerDetails("Bird")), listOf(missing, b.id, a.id))))

    fun stalePack() {
        check(normalizeStickerPanelCollection(catalog, StickerFilter.COLLECTION, "gone") == (StickerFilter.ALL to null))
        check(normalizeStickerPanelCollection(catalog, StickerFilter.COLLECTION, null) == (StickerFilter.ALL to null))
    }
    fun validPackAndOtherFilters() {
        check(normalizeStickerPanelCollection(catalog, StickerFilter.COLLECTION, pack.id) == (StickerFilter.COLLECTION to pack.id))
        StickerFilter.entries.filter { it != StickerFilter.COLLECTION }.forEach {
            check(normalizeStickerPanelCollection(catalog, it, pack.id) == (it to null))
        }
    }
    fun packAndRecentsOrdering() {
        check(catalog.query(StickerFilter.COLLECTION, pack.id) == listOf(b, a))
        check(catalog.query(StickerFilter.RECENT) == listOf(b, a))
        check(catalog.query(StickerFilter.FAVORITES) == listOf(a))
    }
    fun combinedSearchAndSort() {
        check(catalog.query(StickerFilter.COLLECTION, pack.id, "ANIMALS", StickerSort.SIZE) == listOf(a, b))
        check(catalog.query(search = "pet") == listOf(a))
        check(catalog.query(search = "image/gif") == listOf(b))
        check(catalog.query(sort = StickerSort.NAME) == listOf(b, a))
    }
    fun immutableMediaAndEmptyResults() {
        check(catalog.query(search = "none").isEmpty())
        check(catalog.query() == listOf(a, b))
        check(catalog.query(search = "gif").single().media.animated)
        check(catalog.query(search = "cat").single() === a)
    }
}

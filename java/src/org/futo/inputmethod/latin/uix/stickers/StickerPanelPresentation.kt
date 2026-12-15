package org.futo.inputmethod.latin.uix.stickers

/** Never retain a vanished pack or a pack ID outside the collection filter. */
internal fun normalizeStickerPanelCollection(catalog: StickerCatalog, filter: StickerFilter, collection: String?): Pair<StickerFilter, String?> =
    if (filter != StickerFilter.COLLECTION) filter to null
    else if (catalog.library.collections.any { it.id == collection }) filter to collection
    else StickerFilter.ALL to null

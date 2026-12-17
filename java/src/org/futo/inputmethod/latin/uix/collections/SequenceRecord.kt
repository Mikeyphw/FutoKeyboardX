package org.futo.inputmethod.latin.uix.collections

import java.util.Locale

/** Preserve every Unicode scalar, including newlines, ZWJ, variation selectors and spaces. */
internal fun validSequenceUnicode(text: String): Boolean {
    var i = 0
    while (i < text.length) {
        val c = text[i++]
        if (c.isHighSurrogate()) {
            if (i >= text.length || !text[i++].isLowSurrogate()) return false
        } else if (c.isLowSurrogate()) return false
    }
    return true
}

/** Editor validation shares the storage model's exact text rules. Collection names retain the store's trim policy. */
internal fun validSequenceEditorLabel(label: String) =
    label.length <= 120 && label.none { it.isISOControl() } && validSequenceUnicode(label)
internal fun validSequenceEditorText(text: String) =
    text.length in 1..SequenceRecord.MAX_TEXT && validSequenceUnicode(text)
internal fun validCollectionEditorName(name: String): Boolean {
    val trimmed = name.trim()
    return trimmed.isNotBlank() && trimmed.length <= 80 && trimmed.none { it.isISOControl() } && validSequenceUnicode(trimmed)
}

data class SequenceDraft(val label: String, val text: String, val favorite: Boolean = false) {
    init {
        require(validSequenceEditorLabel(label)) { "Invalid label" }
        require(validSequenceEditorText(text)) { "Invalid sequence text" }
    }
}

data class SequenceRecord(val id: String, val label: String, val text: String, val favorite: Boolean = false) {
    init { require(validId(id)); SequenceDraft(label, text, favorite) }
    val entry: CollectionEntry get() = CollectionEntry(CollectionKind.EMOJI_SEQUENCE, id)
    val draft: SequenceDraft get() = SequenceDraft(label, text, favorite)
    companion object {
        const val MAX_TEXT = 16384
        const val MAX_ITEMS = 512
        const val MAX_RECENTS = 64
    }
}

/** Sticker presentation data is separate from immutable original media, but shares the
 * collection transaction so favorites, recents and memberships cannot diverge. */
internal fun validStickerId(id: String) = id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }

data class StickerDetails(val label: String = "", val favorite: Boolean = false, val tags: List<String> = emptyList()) {
    init {
        require(label.length <= 120 && label == label.trim() && label.none { it.isISOControl() } && validSequenceUnicode(label))
        require(tags.size <= 16 && tags.distinctBy { it.lowercase(Locale.ROOT) }.size == tags.size)
        require(tags.all { it.length in 1..40 && it == it.trim() && ',' !in it && it.none(Char::isISOControl) && validSequenceUnicode(it) })
    }
}

data class StickerShelf(val details: Map<String, StickerDetails> = emptyMap(), val recents: List<String> = emptyList()) {
    init {
        require(details.size <= MAX_ITEMS && details.keys.all(::validStickerId))
        require(recents.size <= MAX_RECENTS && recents.distinct().size == recents.size && recents.all(::validStickerId))
    }
    companion object { const val MAX_ITEMS = 256; const val MAX_RECENTS = 64 }
}

data class SequenceLibrary(
    val collections: List<KeyboardCollection> = emptyList(),
    val sequences: List<SequenceRecord> = emptyList(),
    val recents: List<String> = emptyList(),
    val stickers: StickerShelf = StickerShelf()
) {
    fun query(filter: SequenceFilter = SequenceFilter.ALL, collection: String? = null, search: String = ""): List<SequenceRecord> {
        val byId = sequences.associateBy { it.id }
        val selected = when (filter) {
            SequenceFilter.ALL -> sequences
            SequenceFilter.FAVORITES -> sequences.filter { it.favorite }
            SequenceFilter.RECENT -> recents.mapNotNull(byId::get)
            SequenceFilter.COLLECTION -> collections.firstOrNull { it.id == collection }?.entries.orEmpty()
                .filter { it.kind == CollectionKind.EMOJI_SEQUENCE }.mapNotNull { byId[it.id] }
        }
        val term = search.lowercase(Locale.ROOT)
        return if (term.isEmpty()) selected else selected.filter {
            it.label.lowercase(Locale.ROOT).contains(term) || it.text.lowercase(Locale.ROOT).contains(term)
        }
    }
}

enum class SequenceFilter { ALL, FAVORITES, RECENT, COLLECTION }

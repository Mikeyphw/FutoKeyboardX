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

data class SequenceDraft(val label: String, val text: String, val favorite: Boolean = false) {
    init {
        require(label.length <= 120 && label.none { it.isISOControl() } && validSequenceUnicode(label)) { "Invalid label" }
        require(text.length in 1..SequenceRecord.MAX_TEXT && validSequenceUnicode(text)) { "Invalid sequence text" }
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

data class SequenceLibrary(
    val collections: List<KeyboardCollection> = emptyList(),
    val sequences: List<SequenceRecord> = emptyList(),
    val recents: List<String> = emptyList()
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

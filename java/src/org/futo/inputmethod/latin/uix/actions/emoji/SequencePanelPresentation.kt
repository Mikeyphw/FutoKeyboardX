package org.futo.inputmethod.latin.uix.actions.emoji

import org.futo.inputmethod.latin.uix.collections.KeyboardCollection
import org.futo.inputmethod.latin.uix.collections.SequenceFilter
import org.futo.inputmethod.latin.uix.collections.SequenceLibrary
import org.futo.inputmethod.latin.uix.collections.SequenceRecord

/** Session-local selection. A deleted collection never leaves the panel on a dead filter. */
internal data class SequencePanelSelection(
    val filter: SequenceFilter = SequenceFilter.ALL,
    val collection: String? = null
) {
    fun normalized(library: SequenceLibrary): SequencePanelSelection = when {
        filter != SequenceFilter.COLLECTION -> copy(collection = null)
        library.collections.none { it.id == collection } -> SequencePanelSelection()
        else -> this
    }
}

internal data class SequencePanelPresentation(
    val selection: SequencePanelSelection,
    val rows: List<SequenceRecord>,
    val collections: List<KeyboardCollection>,
    val emptyLibrary: Boolean,
    val hasRecents: Boolean
)

/** Preserve library order, exact Unicode and the established search semantics. */
internal fun presentSequencePanel(library: SequenceLibrary, selection: SequencePanelSelection, query: String): SequencePanelPresentation {
    val active = selection.normalized(library)
    return SequencePanelPresentation(active, library.query(active.filter, active.collection, query),
        library.collections, library.sequences.isEmpty(), library.query(SequenceFilter.RECENT).isNotEmpty())
}
